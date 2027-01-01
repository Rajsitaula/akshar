# Akshar Contributor Quick-Start Guide / योगदानकर्ता द्रुत-सुरुवात मार्गदर्शिका

Welcome to the **Akshar (अक्षर) Nepali Language Technology Ecosystem**!
**अक्षर (Akshar)** खुला-स्रोत नेपाली किबोर्ड र भाषा प्रविधि इकोसिस्टममा हार्दिक स्वागत छ।

---

## English

Akshar welcomes contributions from developers, QA testers, typists, linguists, teachers, translators, and everyday Nepali speakers. **No coding skills are required for linguistic contributions!**

### 1. Contribution Tracks

#### Track A: Developers & Code Contributors
- **Android Keyboard & KMP Engine (`app/`, `core/nepali-linguistics/`)**:
  ```bash
  ./gradlew assembleOfflineDebug
  ./gradlew :core:nepali-linguistics:jvmTest :app:testOfflineDebugUnitTest
  ```
- **iOS Keyboard (`ios/`, `core/nepali-linguistics/`)**:
  ```bash
  ./gradlew -Pakshar.kmpOnly=true :core:nepali-linguistics:assembleNepaliLinguisticsKitDebugXCFramework
  ```
- **Bilingual Website & Akshar Lab (`website/`)**:
  ```bash
  cd website && npm ci && npm run check && npm test
  ```

#### Track B: QA Testers & Physical Device Verification
- Test prebuilt alpha APKs from [GitHub Releases](https://github.com/Rajsitaula/akshar/releases) on real Android hardware across OEMs (Samsung, Xiaomi, Pixel).
- Verify Devanagari Unicode composition (ि, ङ्क, conjuncts), cursor movement, and password field isolation.
- Report issues using the **[Bug Report Template](https://github.com/Rajsitaula/akshar/issues/new?template=bug_report.yml)** or **[Crash Report Template](https://github.com/Rajsitaula/akshar/issues/new?template=crash_report.yml)**.

#### Track C: Typists, Linguists & Akshar Lab Reviewers (No Coding Required)
- **Akshar Lab (`/lab`)**: Three choices, no account needed: check words, fix a word, or add a word on the [Akshar Website](https://projectakshar.org/lab).
- **Check Words (`/lab/words`)**: One word at a time, both from the word queue and from visitors. Say whether a word is valid, choose between spellings, tag regional words, and check sentences, Romanized mappings and word forms. "I do not know" is always an answer. Report a spelling or suggest something at `/lab/words/suggest`; add a missing word at `/lab/dictionary`. Answers are CC0-1.0 and are reviewed before anyone considers them for the dictionary.
- **Bakaman Ergonomics**: Test traditional Bakaman (बकमान) layouts and report muscle-memory gaps via the **[Bakaman Layout Issue Template](https://github.com/Rajsitaula/akshar/issues/new?template=bakaman_layout.yml)**.
- **Transliteration & Vocabulary**: Suggest missing words or corrections via **[Transliteration Template](https://github.com/Rajsitaula/akshar/issues/new?template=transliteration.yml)** or **[Nepali Suggestion Template](https://github.com/Rajsitaula/akshar/issues/new?template=nepali_suggestion.yml)**.

---

### 2. Maintainer Triage Checklist & SLA

Maintainers follow the operational triage workflow defined in [docs/PROJECT_MANAGEMENT.md](PROJECT_MANAGEMENT.md):

1. **Initial Labeling**: New issues receive `needs-triage` and map to the deterministic `area:*` workstream label.
2. **Privacy Verification**: Ensure no private text, passwords, OTPs, or personal messages are included.
3. **Status Progression**:
   - `Backlog` / `Ready` -> `In Progress` (when claimed / Draft PR opened).
   - `In Progress` -> `Review` (when PR is submitted for review).
   - `Review` -> `Testing` -> `Done` (gated by merged PR and completion evidence).
4. **Target SLA**: Initial triage within **48 hours** for community reports.

---

## नेपाली (Nepali)

अक्षर (Akshar) मा योगदान दिन कोडिङ जान्नै पर्छ भन्ने छैन। नेपाली भाषा प्रेमी, टाइपकर्ता, र प्रयोगकर्ताहरूले सहजै योगदान गर्न सक्नुहुन्छ।

### १. योगदानका पाटाहरू (Contribution Tracks)

#### १) नेपाली भाषा, शब्दकोश र अक्षर ल्याब (Akshar Lab - बिना कोडिङ)
- **अक्षर ल्याब (`/lab`)**: [projectakshar.org/lab](https://projectakshar.org/lab) मा गई रोमानाइज्ड-नेपाली शब्द जोडाहरू र वाक्यहरू परीक्षण तथा प्रमाणीकरण गर्नुहोस्।
- **शब्द जाँच (`/lab/words`)**: शब्द सही हो कि होइन, कुन हिज्जे पहिले आउनुपर्छ, क्षेत्रीय शब्द, वाक्य, रोमनाइज्ड जोडी र शब्द रूप जाँच्नुहोस्। "मलाई थाहा छैन" पनि सधैँ एउटा उत्तर हो। हिज्जे रिपोर्ट वा सुझावका लागि `/lab/words/suggest`, छुटेको शब्द थप्न `/lab/dictionary` प्रयोग गर्नुहोस्। उत्तरहरू CC0-1.0 अन्तर्गत हुन्छन् र शब्दकोशमा राख्नुअघि सम्पादकले जाँच्छन्।
- **बकमान (Bakaman) लेआउट**: परम्परागत बकमान लेआउट प्रयोग गरी गल्ती वा अप्ठ्यारो कुञ्जीहरू **[Bakaman Issue Template](https://github.com/Rajsitaula/akshar/issues/new?template=bakaman_layout.yml)** मार्फत रिपोर्ट गर्नुहोस्।
- **शब्दकोश र सुझाव**: छुटिएका शब्द वा अटो-करेक्टका समस्याहरू **[Nepali Suggestion Template](https://github.com/Rajsitaula/akshar/issues/new?template=nepali_suggestion.yml)** बाट पठाउनुहोस्।

#### २) मोबाइल परीक्षण (QA Testing)
- एन्ड्रोइड फोनमा किबोर्ड प्रयोग गरी विभिन्न एपहरूमा (WhatsApp, Facebook, Banking Apps) टाइप गर्दा आउने समस्या रिपोर्ट गर्नुहोस्।

#### ३) सफ्टवेयर विकास (Developers)
- Android (Kotlin/Compose), iOS (Swift), Engine (KMP), र Website (SvelteKit) मा [CONTRIBUTING.md](../CONTRIBUTING.md) अनुसार काम गर्नुहोस्।

---

## Privacy & Safety / गोपनीयता र सुरक्षा

- **गोपनीयता पहिलो प्राथमिकता**: कहिल्यै पनि पासवर्ड, ओटीपी (OTP), व्यक्तिगत म्यासेज वा प्राइभेट डाटा स्क्रीनशट वा इस्युमा नपठाउनुहोस्।
- **Strict Offline**: अक्षर किबोर्ड पूर्ण रूपमा अफलाइन र सुरक्षित छ।
