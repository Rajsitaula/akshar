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

// ---------------------------------------------------------------------------------------------
// Site shell + redesigned home (docs/website-redesign/05). Every string ships in en and ne.
// ---------------------------------------------------------------------------------------------

export interface SiteCopy {
	skip: string;
	nav: {
		home: string;
		keyboard: string;
		transliteration: string;
		playground: string;
		voice: string;
		community: string;
		signIn: string;
		getAkshar: string;
		menu: string;
		close: string;
		primary: string;
		langToggle: string;
		themeToLight: string;
		themeToDark: string;
	};
	footer: {
		tagline: string;
		product: string;
		community: string;
		project: string;
		legal: string;
		support: string;
		supportBody: string;
		donate: string;
		releases: string;
		release: string;
		lab: string;
		contributors: string;
		corpus: string;
		about: string;
		roadmap: string;
		developers: string;
		docs: string;
		benchmark: string;
		privacy: string;
		security: string;
		licenses: string;
		download: string;
		upstream: string;
		copyright: string;
	};
	hero: {
		title: string;
		subtitle: string;
		cta: string;
	};
	sections: {
		layoutsTitle: string;
		layoutsBody: string;
		layoutsTry: string;
		stickersTitle: string;
		stickersBody: string;
		romanTitle: string;
		romanBody: string;
		romanLink: string;
		romanPlay: string;
		openTitle: string;
		openBody: string;
		openPlayground: string;
		openVoice: string;
		openCommunity: string;
		openSupport: string;
		downloadTitle: string;
		downloadBody: string;
		strict: string;
		strictBody: string;
		complete: string;
		completeBody: string;
		full: string;
		fullBody: string;
		downloadCta: string;
	};
	keyboardPage: {
		title: string;
		lead: string;
		metaDescription: string;
	};
}

export const SITE_COPY: Record<Locale, SiteCopy> = {
	en: {
		skip: 'Skip to content',
		nav: {
			home: 'Home',
			keyboard: 'Keyboard',
			transliteration: 'Transliteration',
			playground: 'Playground',
			voice: 'Voice Lab',
			community: 'Community',
			signIn: 'Sign in',
			getAkshar: 'Get Akshar',
			menu: 'Open menu',
			close: 'Close menu',
			primary: 'Primary navigation',
			langToggle: 'Switch language to Nepali',
			themeToLight: 'Switch to light theme',
			themeToDark: 'Switch to dark theme'
		},
		footer: {
			tagline: 'Your language. Your keyboard. Your privacy.',
			product: 'Product',
			community: 'Community',
			project: 'Project',
			legal: 'Trust and legal',
			support: 'Support Akshar',
			supportBody: 'Donate, or help in other ways to keep Akshar free.',
			donate: 'Donate',
			releases: 'Changelog',
			release: `Current release ${CURRENT_RELEASE_TAG}`,
			lab: 'Akshar Lab',
			contributors: 'Contributors',
			corpus: 'Corpus',
			about: 'About',
			roadmap: 'Roadmap',
			developers: 'Developers',
			docs: 'Docs',
			benchmark: 'Benchmark',
			privacy: 'Privacy',
			security: 'Security',
			licenses: 'Licenses',
			download: 'Download',
			upstream:
				'Akshar is an independent Apache-2.0 derivative of FlorisBoard. Upstream Git history and notices are preserved; Akshar is not affiliated with or endorsed by the FlorisBoard project.',
			copyright: '© 2026 The Akshar Contributors. Apache-2.0 software, CC0-1.0 Lab corpus.'
		},
		hero: {
			title: 'हाम्रो भाषा, हाम्रो अक्षर।',
			subtitle: 'The free, open-source Nepali keyboard for Android. Try the real layouts right here.',
			cta: 'Get Akshar'
		},
		sections: {
			layoutsTitle: 'Six layouts, one keyboard',
			layoutsBody: 'Pick the way you already type. Tap a layout to try it above.',
			layoutsTry: 'Try',
			stickersTitle: 'Stickers that speak Nepali',
			stickersBody: 'Original Nepali characters and the animated Momo Couple, drawn for Akshar.',
			romanTitle: 'Type English letters, get Nepali',
			romanBody: 'Romanized typing turns everyday spelling into Devanagari as you write.',
			romanLink: 'How transliteration works',
			romanPlay: 'Type it',
			openTitle: 'Open source, built with the community',
			openBody: 'Improve words, record your voice, or help keep the project going.',
			openPlayground: 'Playground',
			openVoice: 'Voice Lab',
			openCommunity: 'Language Lab',
			openSupport: 'Support',
			downloadTitle: 'Get Akshar for Android',
			downloadBody: 'Three editions. None of them asks for the internet permission.',
			strict: 'Strict Offline',
			strictBody: 'Typing only, smallest download.',
			complete: 'Offline Complete',
			completeBody: 'Adds Shrota on-device Nepali voice typing.',
			full: 'Full',
			fullBody: 'Everything, plus Android system voice.',
			downloadCta: 'Compare editions'
		},
		keyboardPage: {
			title: 'Akshar keyboard',
			lead: 'The same layouts, Smartbar and tools as the Android app, running in your browser.',
			metaDescription:
				'Try the Akshar Nepali keyboard in your browser: Romanized, Bakaman, Varnamala, Unicode Phonetic, Preeti and English layouts with the real Smartbar, Patro, stickers and themes.'
		}
	},
	ne: {
		skip: 'सामग्रीमा जानुहोस्',
		nav: {
			home: 'गृहपृष्ठ',
			keyboard: 'किबोर्ड',
			transliteration: 'रूपान्तरण',
			playground: 'प्रयोगशाला',
			voice: 'स्वर प्रयोगशाला',
			community: 'समुदाय',
			signIn: 'साइन इन',
			getAkshar: 'अक्षर पाउनुहोस्',
			menu: 'मेनु खोल्नुहोस्',
			close: 'मेनु बन्द गर्नुहोस्',
			primary: 'मुख्य नेभिगेसन',
			langToggle: 'भाषा अङ्ग्रेजीमा बदल्नुहोस्',
			themeToLight: 'उज्यालो थिममा बदल्नुहोस्',
			themeToDark: 'अँध्यारो थिममा बदल्नुहोस्'
		},
		footer: {
			tagline: 'तपाईंको भाषा। तपाईंको किबोर्ड। तपाईंको गोपनीयता।',
			product: 'उत्पादन',
			community: 'समुदाय',
			project: 'परियोजना',
			legal: 'विश्वास र कानुनी',
			support: 'अक्षरलाई सहयोग',
			supportBody: 'आर्थिक वा अन्य सहयोग गरेर अक्षरलाई निःशुल्क राख्न मद्दत गर्नुहोस्।',
			donate: 'आर्थिक सहयोग',
			releases: 'परिवर्तन सूची',
			release: `हालको संस्करण ${CURRENT_RELEASE_TAG}`,
			lab: 'अक्षर ल्याब',
			contributors: 'योगदानकर्ता',
			corpus: 'भाषा कोष',
			about: 'हाम्रो बारेमा',
			roadmap: 'कार्ययोजना',
			developers: 'विकासकर्ता',
			docs: 'कागजात',
			benchmark: 'गुणस्तर मापन',
			privacy: 'गोपनीयता',
			security: 'सुरक्षा',
			licenses: 'इजाजतपत्र',
			download: 'डाउनलोड',
			upstream:
				'अक्षर FlorisBoard मा आधारित स्वतन्त्र Apache-2.0 परियोजना हो। मूल Git इतिहास र सूचना सुरक्षित छन्; अक्षर FlorisBoard परियोजनासँग आबद्ध वा समर्थित छैन।',
			copyright: '© २०२६ अक्षर योगदानकर्ताहरू। Apache-2.0 सफ्टवेयर, CC0-1.0 ल्याब भाषा कोष।'
		},
		hero: {
			title: 'हाम्रो भाषा, हाम्रो अक्षर।',
			subtitle: 'एन्ड्रोइडका लागि निःशुल्क, खुला स्रोत नेपाली किबोर्ड। यहीँ वास्तविक लेआउट चलाएर हेर्नुहोस्।',
			cta: 'अक्षर पाउनुहोस्'
		},
		sections: {
			layoutsTitle: 'छ लेआउट, एउटै किबोर्ड',
			layoutsBody: 'तपाईं जसरी टाइप गर्नुहुन्छ, त्यही रोज्नुहोस्। माथि चलाउन लेआउटमा थिच्नुहोस्।',
			layoutsTry: 'चलाउनुहोस्',
			stickersTitle: 'नेपाली बोल्ने स्टिकर',
			stickersBody: 'अक्षरका लागि कोरिएका मौलिक नेपाली पात्र र चल्ने मम जोडी।',
			romanTitle: 'अङ्ग्रेजी अक्षर लेख्नुहोस्, नेपाली पाउनुहोस्',
			romanBody: 'रोमनाइज्ड टाइपिङले दैनिक हिज्जेलाई लेख्दै गर्दा देवनागरीमा बदल्छ।',
			romanLink: 'रूपान्तरण कसरी काम गर्छ',
			romanPlay: 'टाइप गर्नुहोस्',
			openTitle: 'खुला स्रोत, समुदायसँगै निर्मित',
			openBody: 'शब्द सुधार्नुहोस्, आफ्नो आवाज रेकर्ड गर्नुहोस्, वा परियोजनालाई निरन्तरता दिन सहयोग गर्नुहोस्।',
			openPlayground: 'प्रयोगशाला',
			openVoice: 'स्वर प्रयोगशाला',
			openCommunity: 'भाषा ल्याब',
			openSupport: 'सहयोग',
			downloadTitle: 'एन्ड्रोइडका लागि अक्षर',
			downloadBody: 'तीन संस्करण। कुनैले पनि इन्टरनेट अनुमति माग्दैन।',
			strict: 'Strict Offline',
			strictBody: 'टाइपिङ मात्र, सबैभन्दा सानो डाउनलोड।',
			complete: 'Offline Complete',
			completeBody: 'श्रोता: फोनभित्रै चल्ने नेपाली स्वर टाइपिङ।',
			full: 'Full',
			fullBody: 'सबै सुविधा, एन्ड्रोइड प्रणाली स्वरसहित।',
			downloadCta: 'संस्करण तुलना गर्नुहोस्'
		},
		keyboardPage: {
			title: 'अक्षर किबोर्ड',
			lead: 'एन्ड्रोइड एपकै लेआउट, स्मार्टबार र उपकरण, तपाईंको ब्राउजरमै।',
			metaDescription:
				'अक्षर नेपाली किबोर्ड ब्राउजरमै चलाउनुहोस्: रोमनाइज्ड, बकमान, वर्णमाला, युनिकोड ध्वन्यात्मक, प्रीति र अङ्ग्रेजी लेआउट, वास्तविक स्मार्टबार, पात्रो, स्टिकर र थिमसहित।'
		}
	}
};
