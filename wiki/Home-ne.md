🌐 **Language:** [English](Home) | **नेपाली**

> [!NOTE]
> **अनुवाद स्थिति (Translation Status):** यो नेपाली पृष्ठ प्रारम्भिक सामुदायिक मस्यौदा हो र नेपाली भाषी समीक्षकहरूद्वारा समीक्षाधीन छ। प्राविधिक शब्द, कमाण्ड र फाइल पथहरू अङ्ग्रेजी मूल संस्करणअनुसार यथावत् राखिएका छन्। सुधारका लागि [भाषा योगदान](Linguistic-Contributions-ne) हेर्नुहोस्।

# अक्षर (Akshar) - खुला नेपाली भाषा प्रविधि

**तपाईंको भाषा। तपाईंको किबोर्ड। तपाईंको गोपनीयता।**  
*(Your language. Your keyboard. Your privacy.)*

**अक्षर (Akshar)** को आधिकारिक विकीमा स्वागत छ। अक्षर एक स्वतन्त्र, समुदाय-निर्देशित, निःशुल्क, खुला-स्रोत (open-source), विज्ञापनरहित र गोपनीयता-केन्द्रित **नेपाली भाषा प्रविधि इकोसिस्टम** हो, जसको मुख्य उत्पादन **अक्षर किबोर्ड (Akshar Keyboard)** हो।

<p align="center">
  <img src="https://raw.githubusercontent.com/Rajsitaula/akshar/main/docs/assets/screenshots/akshar-collage.png" alt="अक्षर एन्ड्रोइड किबोर्डका वास्तविक स्क्रिनसटहरू" width="100%">
</p>

> [!NOTE]
> **परियोजनाको वर्तमान चरण (Active Alpha):** अक्षर हाल **सक्रिय प्रारम्भिक विकास (Alpha)** चरणमा छ र अझै **production-ready छैन**। परीक्षण र सामुदायिक सुझावका लागि Android Alpha pre-release APK उपलब्ध छन्; भाषा शुद्धता, भौतिक उपकरण परीक्षण र iOS समर्थन निरन्तर विकासमा छन्।

---

## हालको परियोजना स्थिति

<!-- AKSHAR:GENERATED:START id="home-status-ne" -->
| विवरण | प्रमाणित वर्तमान अवस्था | स्रोत |
| :--- | :--- | :--- |
| **हालको संस्करण** | `0.9.0-alpha.1` (प्रारम्भिक अल्फा - अझै उत्पादन-तयार होइन) | [`gradle.properties`](https://github.com/Rajsitaula/akshar/blob/main/gradle.properties) |
| **एप्लिकेसन आईडी** | `org.projectakshar.keyboard` (डिबग बिल्डमा `.debug`) | [`gradle.properties`](https://github.com/Rajsitaula/akshar/blob/main/gradle.properties) |
| **एन्ड्रोइड समर्थन** | Android 8.0+ (`minSdk` `26`, `targetSdk` `36`) | [`gradle.properties`](https://github.com/Rajsitaula/akshar/blob/main/gradle.properties) |
| **कठोर अफलाइन अनुमति** | `INTERNET` र `RECORD_AUDIO` शून्य (2 अनुमति मात्र) | [`app/src/main/AndroidManifest.xml`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/AndroidManifest.xml) |
| **अफलाइन शब्दकोश** | <!--lex:entries-->165,474<!--/lex--> नेपाली (<!--lex:from-hunspell-->49,931<!--/lex--> MPP Hunspell शब्दकोशबाट, LGPL-2.1-only; <!--lex:from-own-lists-->303<!--/lex--> परियोजनाका आफ्नै सूचीबाट; <!--lex:from-admitted-->115,240<!--/lex--> खुला स्रोतको प्रमाणका आधारमा थपिएका; स्रोत र लाइसेन्स: [नेपाली शब्दभण्डारको स्रोत](https://github.com/Rajsitaula/akshar/blob/main/docs/LEXICON_PROVENANCE.md)) + 58,000 अंग्रेजी (SCOWL) | [`PROVENANCE.json`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/assets/ime/dict/ne_NP/PROVENANCE.json) |
| **साझा KMP इन्जिन** | 51 सार्वजनिक API (`JVM` + `NepaliLinguisticsKit`) | [`core/nepali-linguistics/build.gradle.kts`](https://github.com/Rajsitaula/akshar/blob/main/core/nepali-linguistics/build.gradle.kts) |
| **बेन्चमार्क बीज सेट** | 215 बीज परीक्षण उदाहरण (लक्ष्य: 5,000) | [`benchmarks/datasets/MANIFEST.json`](https://github.com/Rajsitaula/akshar/blob/main/benchmarks/datasets/MANIFEST.json) |
| **स्वचालित परीक्षणहरू** | 153 परीक्षण फाइलहरू (1,653 परीक्षण केसहरू) | [`Akshar CI`](https://github.com/Rajsitaula/akshar/blob/main/.github/workflows/android.yml) |
<!-- AKSHAR:GENERATED:END id="home-status-ne" -->

---

## Android Alpha डाउनलोड गर्नुहोस् (`v0.9.0-alpha.1`)

यस रिलिजदेखि अक्षर तीन Android संस्करणमा आउँछ। कुनै पनि संस्करणमा `INTERNET` अनुमति छैन, र तीनै संस्करणको एप आईडी र हस्ताक्षर एउटै भएकाले एउटामाथि अर्को इन्स्टल गर्न सकिन्छ। यस रिलिजको कुनै पनि कुरा परियोजनाले अहिलेसम्म फोनमा परीक्षण गरेको छैन; भ्वाइस टाइपिङ, न्युरल रूपान्तरण र इमोजी स्टुडियो प्रयोगात्मक हुन्।

### विकल्प १: गुगल प्ले क्लोज्ड टेस्टिङ (Offline Complete संस्करण)
अक्षर (`org.projectakshar.keyboard`) गुगल प्लेको बन्द परीक्षणमा छ। `v0.9.0-alpha.1` देखि Play मा **Offline Complete संस्करण** जान्छ (`INTERNET` छैन; `RECORD_AUDIO` चाहिँ माइक्रोफोन कुञ्जी थिचेपछि फोनमै हुने नेपाली भ्वाइस टाइपिङका लागि मात्र)। `v0.8.0-alpha.1` सम्म Play मा Strict Offline संस्करण थियो, र Play को अपडेट GitHub रिलिजपछि अपलोड हुने भएकाले परीक्षकहरूकहाँ केही ढिलो पुग्न सक्छ।

१. सबैभन्दा पहिले तलको फाराम भर्नुहोस्: https://forms.gle/YvtEwjhJ9dVjb53t5  
२. फाराम भरिसकेपछि केही समय पर्खनुहोस्। तपाईंको इमेल ठेगाना परीक्षकहरूको सूचीमा थपिनेछ।  
३. सूचीमा इमेल थपिएपछि तलको लिङ्कमा गएर परीक्षणमा सहभागी हुनुहोस् (Join Testing): https://play.google.com/apps/testing/org.projectakshar.keyboard  
४. त्यसपछि गुगल प्ले स्टोरबाट अक्षर किबोर्ड डाउनलोड गर्नुहोस्: https://play.google.com/store/apps/details?id=org.projectakshar.keyboard

**नोट:** फाराम भर्दा र गुगल प्ले स्टोरमा एउटै गुगल खाता प्रयोग गर्नुहोला। हाम्रो भाषा, हाम्रो अक्षर। 🇳🇵

### विकल्प २: प्रत्यक्ष हस्ताक्षरित APK डाउनलोड (कुनै खाता आवश्यक पर्दैन)
स्थायी रूपमा हस्ताक्षरित `v0.9.0-alpha.1` pre-release सिधै GitHub Releases बाट डाउनलोड गर्नुहोस्:

- **[Strict Offline संस्करण (`akshar-v0.9.0-alpha.1-offline.apk`)](https://github.com/Rajsitaula/akshar/releases/download/v0.9.0-alpha.1/akshar-v0.9.0-alpha.1-offline.apk)** - `INTERNET` र `RECORD_AUDIO` दुवै अनुमति नभएको संस्करण। यसमा न्युरल रोमनाइज्ड रूपान्तरणका लागि ONNX Runtime र रूपान्तरण मोडेल छन्; बोली चिन्ने मोडेल छैन र यसले माइक्रोफोन खोल्न सक्दैन।
- **[Offline Complete संस्करण (`akshar-v0.9.0-alpha.1-offline-complete.apk`)](https://github.com/Rajsitaula/akshar/releases/download/v0.9.0-alpha.1/akshar-v0.9.0-alpha.1-offline-complete.apk)** - Strict Offline का सबै सुविधा र सँगै आउने Shrota मोडेलबाट फोनमै हुने नेपाली भ्वाइस टाइपिङ (`RECORD_AUDIO` भ्वाइस टाइपिङका लागि मात्र; `INTERNET` छैन)। विकासका बेला यसलाई Offline Voice भनिन्थ्यो।
- **[Full संस्करण (`akshar-v0.9.0-alpha.1-full.apk`)](https://github.com/Rajsitaula/akshar/releases/download/v0.9.0-alpha.1/akshar-v0.9.0-alpha.1-full.apk)** - Offline Complete का सबै सुविधा र Android को आफ्नै स्पिच सेवाबाट हुने भ्वाइस टाइपिङ (`RECORD_AUDIO`; एपमा `INTERNET` छैन)।
- **[रिलिज नोट, SBOM, लाइसेन्स सूचना र `SHA256SUMS.txt`](https://github.com/Rajsitaula/akshar/releases/tag/v0.9.0-alpha.1)** | **[सबै GitHub Releases](https://github.com/Rajsitaula/akshar/releases)**

`v0.8.0-alpha.1` सम्मका रिलिजमा फाइलको नाम `akshar-<tag>-offline-release.apk` र `akshar-<tag>-full-release.apk` थियो।

चरणबद्ध मद्दतका लागि **[इन्स्टलेसन गाइड](Installation-ne)** र **[सुरुवात गाइड](Getting-Started-ne)** पढ्नुहोस्।

---

## हाम्रा मूल सिद्धान्तहरू

- **सधैँ निःशुल्क** - कुनै सदस्यता शुल्क (subscription) वा भुक्तानी पर्खाल (paywall) छैन।
- **शून्य विज्ञापन** - कुनै विज्ञापन SDK, प्रायोजित सुझाव वा प्रचार सन्देश छैन।
- **खाता आवश्यक छैन** - इन्स्टल गर्नुहोस् र तुरुन्त टाइप गर्नुहोस्।
- **किस्ट्रोक ट्र्याकिङ शून्य** - प्रयोगकर्ताले टाइप गरेका अक्षर, पासवर्ड वा सन्देश कहिल्यै गोप्य रूपमा सङ्कलन हुँदैनन्।
- **अफलाइन-प्रथम (Offline-First)** - नेपाली बकमान, रोमनाइज्ड ट्रान्सलिटरेसन, शब्द सुझाव, व्यक्तिगत शब्दकोश, हस्तलेखन र विक्रम संवत् उपकरणहरू १००% अफलाइन चल्छन्।
- **इमानदार गुणस्तर मापदण्ड** - गुणस्तर मूल्याङ्कनका लागि Google Gboard लाई बाह्य मापदण्ड मानिएको छ, तर अक्षरले कहिल्यै बन्द-स्रोत कोड वा डेटा नक्कल गर्दैन र प्रमाणित बेन्चमार्क बिना उत्कृष्टताको दाबी गर्दैन।

---

## ३ चरणमा सुरु गर्नुहोस्

1. **[इन्स्टलेसन](Installation-ne)** पृष्ठबाट Google Play Closed Testing वा `org.projectakshar.keyboard` हस्ताक्षरित APK इन्स्टल गर्नुहोस्।
2. **Android Settings → System → Languages & input → On-screen keyboard** बाट **Akshar** सक्रिय गर्नुहोस् (वा **Akshar** एप खोलेर सेटअप गाइड पछ्याउनुहोस्)।
3. तल्लो पङ्क्तिको **झण्डा भाषा स्विच (Flag Language Switch)** बटन प्रयोग गर्नुहोस्:
   - **एक पटक ट्याप (`🇳🇵`, `🇺🇸→🇳🇵`, `🇳🇵अ`, `🇺🇸`)** - बकमान, रोमनाइज्ड नेपाली, सरल वर्णमाला र English QWERTY बीच छिटो बदलिनुहोस्।
   - **लामो समय थिच्नुहोस् (Long-press)** - अक्षरको **Subtype Picker** खोल्नुहोस्।
   - **Spacebar लामो समय थिच्नुहोस्** - Android को **System Keyboard Picker** खोलेर अन्य किबोर्ड (जस्तै Gboard वा FlorisBoard) छान्नुहोस्।

विस्तृत प्रयोग विधि **[सुरुवात गाइड](Getting-Started-ne)** मा हेर्नुहोस्।

---

## मुख्य नेपाली विकी पृष्ठहरू

| पृष्ठ | विवरण |
| :--- | :--- |
| **[सुरुवात गाइड](Getting-Started-ne)** | पहिलो पटक किबोर्ड सेटअप गर्ने र भाषा बदल्ने तरिका |
| **[इन्स्टलेसन](Installation-ne)** | Strict Offline, Offline Complete र Full संस्करण छान्ने र SHA-256 जाँच्ने विधि |
| **[किबोर्ड लेआउटहरू](Keyboard-Layouts-ne)** | बकमान, रोमनाइज्ड, सरल वर्णमाला, English QWERTY र नेपाली अङ्क/चिह्न |
| **[रोमनाइज्ड नेपाली](Romanized-Nepali-ne)** | `chha`/`cha`/`xa` → `छ`, नेपाली-अङ्ग्रेजी मिश्रित टाइपिङ र सर्टकटहरू |
| **[बकमान किबोर्ड](Bakaman-Keyboard-ne)** | परम्परागत MPP/LTK बकमान, प्रीति Half-Shift र देवनागरी युनिकोड नियम |
| **[अफलाइन र गोपनीयता](Offline-Privacy-ne)** | Android अनुमति, संवेदनशील फिल्ड सुरक्षा र शून्य-ट्र्याकिङ प्रतिबद्धता |
| **[प्रायः सोधिने प्रश्नहरू (FAQ)](FAQ-ne)** | सामान्य जिज्ञासा, iOS स्थिति, Gboard तुलना र योगदान |
| **[भाषा योगदान](Linguistic-Contributions-ne)** | कोडिङ बिना नै नेपाली शब्द, रोमनाइज्ड जोडी र लेआउट सुधारमा सहयोग गर्ने तरिका |

अङ्ग्रेजीमा उपलब्ध अतिरिक्त प्राविधिक पृष्ठहरू: [Features](Features), [Troubleshooting](Troubleshooting), [Akshar Engine](Akshar-Engine), [Akshar Corpus](Akshar-Corpus), [Akshar Lab](Akshar-Lab), [Akshar Benchmark](Akshar-Benchmark), [Akshar SDK](Akshar-SDK), [Architecture](Architecture), [Roadmap](Roadmap) ।

---

## अक्षर इकोसिस्टमका ६ स्तम्भहरू

1. **[Akshar Keyboard](Akshar-Keyboard)** - Android 8.0+ किबोर्ड (Strict Offline, Offline Complete र Full) तथा प्रारम्भिक iOS प्रोटोटाइप
2. **[Akshar Engine](Akshar-Engine)** - साझा अफलाइन Kotlin Multiplatform नेपाली भाषा इन्जिन (`:core:nepali-linguistics`)
3. **[Akshar Corpus](Akshar-Corpus)** - खुला, संस्करणबद्ध र स्रोत-प्रमाणित नेपाली भाषिक डेटासेटहरू
4. **[Akshar Lab](Akshar-Lab)** - नेपाली/अङ्ग्रेजी द्विभाषी सामुदायिक वेब प्लेटफर्म र ट्रान्सलिटरेसन प्लेग्राउन्ड
5. **[Akshar Benchmark](Akshar-Benchmark)** - पारदर्शी शुद्धता र गति मापन प्रणाली
6. **[Akshar SDK](Akshar-SDK)** - अन्य एप विकासकर्ताहरूका लागि पुन: प्रयोग योग्य Kotlin/Swift इन्टरफेस

---

## समुदाय, इजाजतपत्र र FlorisBoard प्रति आभार

- **सामुदायिक छलफल:** [GitHub Discussions](https://github.com/Rajsitaula/akshar/discussions) | **त्रुटि रिपोर्ट (Issues):** [GitHub Issues](https://github.com/Rajsitaula/akshar/issues/new/choose)
- **सुरक्षा/गोपनीयता रिपोर्ट:** सार्वजनिक रूपमा होइन, गोप्य रूपमा [GitHub Security Advisories](https://github.com/Rajsitaula/akshar/security/advisories/new) मार्फत पठाउनुहोस्।
- **इजाजतपत्र:** स्रोत कोड **[Apache License 2.0](https://github.com/Rajsitaula/akshar/blob/main/LICENSE)** अन्तर्गत छ।
- **FlorisBoard प्रति आभार:** अक्षर **[FlorisBoard](https://github.com/florisboard/florisboard)** (Apache License 2.0) मा आधारित स्वतन्त्र व्युत्पन्न (derivative) परियोजना हो। अक्षर FlorisBoard सँग आबद्ध वा प्रायोजित छैन, तर त्यसका योगदानकर्ताहरूको आधारभूत कार्यप्रति कृतज्ञ छ। थप विवरणका लागि [Upstream FlorisBoard](Upstream-FlorisBoard) हेर्नुहोस्।
