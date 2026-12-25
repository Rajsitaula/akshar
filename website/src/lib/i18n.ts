import { CURRENT_RELEASE_TAG } from '$lib/releases';

export type Locale = 'en' | 'ne';
export type ThemeMode = 'light' | 'dark';

export interface CopySet {
	brandName: string;
	brandDevanagari: string;
	tagline: string;
	nav: {
		download: string;
		features: string;
		playground: string;
		lab: string;
		corpus: string;
		benchmark: string;
		developers: string;
		docs: string;
	};
	footer: {
		product: string;
		ecosystem: string;
		governance: string;
		community: string;
		upstreamCredit: string;
		privacyBadge: string;
	};
	home: {
		eyebrow: string;
		heroTitle: string;
		heroSubtitle: string;
		ctaDownload: string;
		ctaPlayground: string;
		ctaLab: string;
		alphaNoticeTitle: string;
		alphaNoticeBody: string;
		previewTitle: string;
		previewSubtitle: string;
		previewOpenFull: string;
		pillarsTitle: string;
		pillarsSubtitle: string;
		upstreamTitle: string;
		upstreamBody: string;
	};
	common: {
		verifyQueue: string;
		contributeNow: string;
		githubSource: string;
		copySha: string;
		copied: string;
		alphaStatus: string;
		apacheLicense: string;
		cc0License: string;
		offlineReady: string;
		admin: string;
	};
}

export const COPY: Record<Locale, CopySet> = {
	en: {
		brandName: 'Akshar',
		brandDevanagari: 'अक्षर',
		tagline: 'Your language. Your keyboard. Your privacy.',
		nav: {
			download: 'Download',
			features: 'Features',
			playground: 'Playground',
			lab: 'Akshar Lab',
			corpus: 'Corpus',
			benchmark: 'Benchmark',
			developers: 'Developers',
			docs: 'Docs'
		},
		footer: {
			product: 'Product',
			ecosystem: 'Ecosystem',
			governance: 'Trust & Legal',
			community: 'Community',
			upstreamCredit:
				'Akshar is an independent Apache-2.0 derivative of FlorisBoard, preserving upstream Git history and notices.',
			privacyBadge: 'Zero ads · Zero trackers · Zero silent telemetry · Apache-2.0 & CC0-1.0'
		},
		home: {
			eyebrow: `Open-Source Nepali Language Technology · Alpha ${CURRENT_RELEASE_TAG}`,
			heroTitle: 'A privacy-first Nepali keyboard and open language ecosystem.',
			heroSubtitle:
				'Traditional Bakaman, Preeti-style mode, Direct Unicode Phonetic, Alphabet, and smart Romanized Nepali powered by a compact offline AKD1 engine, open CC0 community corpus, and zero trackers.',
			ctaDownload: `Download Offline APK (${CURRENT_RELEASE_TAG})`,
			ctaPlayground: 'Try Live Playground',
			ctaLab: 'Contribute in Akshar Lab',
			alphaNoticeTitle: 'Transparent Alpha Status',
			alphaNoticeBody:
				`${CURRENT_RELEASE_TAG} ships permanently signed Android APKs (Strict Offline, Offline Complete and Full Editions under org.projectakshar.keyboard, none with the INTERNET permission) with verified SHA-256 checksums, compact AKD1 binary lexicon, and 5 Nepali layouts including Unicode Phonetic. Android daily-driver polish and corpus expansion are our active focus; native iOS and public SDK stability are deferred until Android v1.0 maturity.`,
			previewTitle: 'Live Romanized Nepali Preview',
			previewSubtitle:
				'Try everyday chat spellings (chha / cha / xa, hunchha / hunxa) or mixed Nepali-English sentences directly in your browser.',
			previewOpenFull: 'Open full Playground',
			pillarsTitle: 'The Six Pillars of Akshar',
			pillarsSubtitle:
				'Akshar is more than a single keyboard app - it is an open, auditable foundation for Nepali input across devices and software.',
			upstreamTitle: 'Built on FlorisBoard. Independently Maintained.',
			upstreamBody:
				'Akshar builds upon FlorisBoard’s Apache-2.0 keyboard architecture while preserving upstream Git history and copyright notices. Akshar is independently maintained and not affiliated with or endorsed by the FlorisBoard project.'
		},
		common: {
			verifyQueue: 'Verify Queue',
			contributeNow: 'Contribute',
			githubSource: 'GitHub Repository',
			copySha: 'Copy SHA-256',
			copied: 'Copied',
			alphaStatus: 'Alpha Pre-Release',
			apacheLicense: 'Apache-2.0',
			cc0License: 'CC0-1.0',
			offlineReady: 'Offline-First',
			admin: 'Moderation'
		}
	},
	ne: {
		brandName: 'अक्षर',
		brandDevanagari: 'Akshar',
		tagline: 'तपाईंको भाषा। तपाईंको किबोर्ड। तपाईंको गोपनीयता।',
		nav: {
			download: 'डाउनलोड',
			features: 'सुविधाहरू',
			playground: 'प्रयोगशाला',
			lab: 'अक्षर ल्याब',
			corpus: 'कोष',
			benchmark: 'बेन्चमार्क',
			developers: 'डेभलपर',
			docs: 'कागजात'
		},
		footer: {
			product: 'उत्पादन',
			ecosystem: 'इकोसिस्टम',
			governance: 'गोपनीयता र कानुनी',
			community: 'समुदाय',
			upstreamCredit:
				'अक्षर FlorisBoard मा आधारित स्वतन्त्र Apache-2.0 परियोजना हो, जसमा मूल Git इतिहास र सूचना सुरक्षित छन्।',
			privacyBadge: 'शून्य विज्ञापन · शून्य ट्र्याकर · शून्य गोप्य टेलिमेट्री · Apache-2.0 र CC0-1.0'
		},
		home: {
			eyebrow: `खुला स्रोत नेपाली भाषा प्रविधि · अल्फा ${CURRENT_RELEASE_TAG}`,
			heroTitle: 'गोपनीयता-प्रथम नेपाली किबोर्ड र खुला भाषा इकोसिस्टम।',
			heroSubtitle:
				'परम्परागत बकमान, प्रीति शैली, प्रत्यक्ष युनिकोड ध्वन्यात्मक, वर्णमाला र स्मार्ट रोमनाइज्ड नेपाली - कम्प्याक्ट अफलाइन AKD1 इन्जिन, खुला CC0 सामुदायिक भाषा कोष र शून्य ट्र्याकरसहित।',
			ctaDownload: `अफलाइन APK डाउनलोड (${CURRENT_RELEASE_TAG})`,
			ctaPlayground: 'प्रत्यक्ष प्रयोगशाला चलाउनुहोस्',
			ctaLab: 'अक्षर ल्याबमा योगदान गर्नुहोस्',
			alphaNoticeTitle: 'पारदर्शी अल्फा अवस्था',
			alphaNoticeBody:
				`${CURRENT_RELEASE_TAG} मा प्रमाणित SHA-256 चेकसमसहित स्थायी हस्ताक्षरित एन्ड्रोइड APK (org.projectakshar.keyboard अन्तर्गत पूर्ण अफलाइन, Offline Complete र पूर्ण संस्करण; कुनैमा पनि INTERNET अनुमति छैन), कम्प्याक्ट AKD1 बाइनरी शब्दकोश र युनिकोड ध्वन्यात्मकसहित ५ नेपाली लेआउट उपलब्ध छन्। हाल एन्ड्रोइड दैनिक प्रयोग सुधार र भाषा कोष विस्तार मुख्य प्राथमिकता हुन्; नेटिभ iOS र सार्वजनिक SDK एन्ड्रोइड परिपक्व भएपछि अघि बढाइनेछ।`,
			previewTitle: 'प्रत्यक्ष रोमनाइज्ड नेपाली परीक्षण',
			previewSubtitle:
				'दैनिक च्याट हिज्जे (chha / cha / xa, hunchha / hunxa) वा मिश्रित नेपाली-अङ्ग्रेजी वाक्य ब्राउजरमै टाइप गरेर हेर्नुहोस्।',
			previewOpenFull: 'पूर्ण प्रयोगशाला खोल्नुहोस्',
			pillarsTitle: 'अक्षर इकोसिस्टमका ६ आधारस्तम्भ',
			pillarsSubtitle:
				'अक्षर एउटा किबोर्ड मात्र होइन - विभिन्न उपकरण र सफ्टवेयरका लागि खुला, परीक्षणीय नेपाली भाषा आधार हो।',
			upstreamTitle: 'FlorisBoard को आधारमा निर्मित। स्वतन्त्र रूपमा सञ्चालित।',
			upstreamBody:
				'अक्षर FlorisBoard को Apache-2.0 वास्तुकलामा आधारित छ र मूल Git इतिहास तथा प्रतिलिपि अधिकार सूचना सुरक्षित राख्छ। अक्षर स्वतन्त्र समुदायद्वारा सञ्चालित छ।'
		},
		common: {
			verifyQueue: 'प्रमाणीकरण लाम',
			contributeNow: 'योगदान गर्नुहोस्',
			githubSource: 'GitHub भण्डार',
			copySha: 'SHA-256 कपी',
			copied: 'कपी भयो',
			alphaStatus: 'अल्फा पूर्व-रिलिज',
			apacheLicense: 'Apache-2.0',
			cc0License: 'CC0-1.0',
			offlineReady: 'अफलाइन-प्रथम',
			admin: 'मोडरेसन'
		}
	}
};

export function pickText(locale: Locale, en: string, ne: string): string {
	return locale === 'ne' ? ne : en;
}
