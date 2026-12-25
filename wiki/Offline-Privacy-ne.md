🌐 **Language:** [English](Offline-Privacy) | **नेपाली**

> [!NOTE]
> **अनुवाद स्थिति (Translation Status):** यो नेपाली पृष्ठ प्रारम्भिक सामुदायिक मस्यौदा हो र नेपाली भाषी समीक्षकहरूद्वारा समीक्षाधीन छ। प्राविधिक शब्द, कमाण्ड र फाइल पथहरू अङ्ग्रेजी मूल संस्करणअनुसार यथावत् राखिएका छन्। सुधारका लागि [भाषा योगदान](Linguistic-Contributions-ne) हेर्नुहोस्।

# अफलाइन-प्रथम संरचना र गोपनीयता ग्यारेन्टी

**तपाईंको भाषा। तपाईंको किबोर्ड। तपाईंको गोपनीयता।**

किबोर्डले तपाईंले टाइप गर्ने लगभग सबै कुरा देख्छ - सन्देश, खोज, नोट र निजी फारमहरू। त्यसैले अक्षरले किबोर्डलाई **सुरक्षा-संवेदनशील सफ्टवेयर** का रूपमा निर्माण गर्छ र केवल वाचा होइन, प्रमाणित गर्न मिल्ने प्राविधिक सुरक्षा दिन्छ।

विस्तृत नीतिका लागि [`PRIVACY.md`](https://github.com/Rajsitaula/akshar/blob/main/PRIVACY.md) हेर्नुहोस्।

---

## अपरिवर्तनीय गोपनीयता प्रतिबद्धता

अक्षरले कहिल्यै गोप्य रूपमा यी विवरण सङ्कलन, लग वा अपलोड गर्दैन:

- तपाईंले टाइप गरेका अक्षर (keystrokes) वा वाक्यहरू
- पासवर्ड, PIN, OTP वा बैंकिङ विवरण
- क्लिपबोर्ड सामग्री वा क्लिपबोर्ड इतिहास
- व्यक्तिगत शब्दकोश वा अस्वीकृत सुधार इतिहास
- निजी सन्देश, सम्पर्क सूची वा संवेदनशील फिल्डको पाठ
- विज्ञापन पहिचानकर्ता (ad IDs) वा पृष्ठभूमि ट्र्याकिङ

अक्षरमा **कुनै अनिवार्य खाता छैन**, **शून्य विज्ञापन** छन् र प्रयोगकर्ताको डेटा कहिल्यै बिक्री वा साझेदारी हुँदैन।

---

## Android अनुमति तालिका (Manifest बाट प्रमाणित)

[`app/src/main/AndroidManifest.xml`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/AndroidManifest.xml), [`app/src/voice/AndroidManifest.xml`](https://github.com/Rajsitaula/akshar/blob/main/app/src/voice/AndroidManifest.xml) र [`app/src/full/AndroidManifest.xml`](https://github.com/Rajsitaula/akshar/blob/main/app/src/full/AndroidManifest.xml) अनुसार (`v0.9.0-alpha.1` देखि तीन संस्करण छन्; Offline Complete को बिल्ड नाम `voice` हो):

| Android अनुमति | Strict Offline संस्करण (`offline`) | Offline Complete संस्करण (`voice`) | Full संस्करण (`full`) | उद्देश्य |
| :--- | :--- | :--- | :--- | :--- |
| `android.permission.INTERNET` | **छैन (CI द्वारा प्रमाणित)** | **छैन (CI द्वारा प्रमाणित)** | **हाल छैन** *(भविष्यका ऐच्छिक जडित सुविधाका लागि मात्र)* | तीनै संस्करणमा मूल टाइपिङ, शब्दकोश र उपकरणहरू १००% अफलाइन चल्छन्। |
| `android.permission.RECORD_AUDIO` | **छैन (CI द्वारा प्रमाणित)** | **घोषित** *(runtime अनुमति)* | **घोषित** *(runtime अनुमति)* | भ्वाइस टाइपिङका लागि मात्र, माइक्रोफोन कुञ्जी ट्याप गरेपछि मात्र प्रयोग हुन्छ; पासवर्ड फिल्डमा कहिल्यै होइन। |
| `android.permission.VIBRATE` | घोषित | घोषित | घोषित | ऐच्छिक कि-प्रेस कम्पन (haptics) का लागि। |
| `android.permission.POST_NOTIFICATIONS` | घोषित | घोषित | घोषित | Android 13+ मा ऐच्छिक स्थानीय crash सूचनाका लागि। |
| `android.permission.CAMERA` / `READ_CONTACTS` / `LOCATION` | **छैन** | **छैन** | **छैन** | कहिल्यै मागिँदैन। |

---

## आफैँ कसरी प्रमाणित गर्ने?

अक्षरको स्वचालित CI ([`android.yml`](https://github.com/Rajsitaula/akshar/blob/main/.github/workflows/android.yml)) ले हरेक बिल्डमा Strict Offline संस्करणको merged manifest मा `INTERNET` वा `RECORD_AUDIO` छैन भनी जाँच्छ। तपाईं आफैँ पनि डाउनलोड गरेको APK मा यो कमाण्ड चलाएर जाँच्न सक्नुहुन्छ:

```bash
aapt2 dump permissions akshar-<version>-offline-debug.apk
```

---

## संवेदनशील फिल्ड, क्लिपबोर्ड र स्थानीय भण्डारण सुरक्षा

1. **क्लिपबोर्ड गोपनीयता सुरक्षा:**
   - ऐच्छिक स्थानीय क्लिपबोर्ड इतिहास **Settings → Clipboard** बाट जुनसुकै बेला बन्द वा खाली गर्न सकिन्छ।
   - **Incognito मोड**, `IME_FLAG_NO_PERSONALIZED_LEARNING`, **पासवर्ड/PIN फिल्ड** र **`EXTRA_IS_SENSITIVE`** चिह्न भएका क्लिपहरूमा क्लिपबोर्ड भण्डारण, मिडिया क्लोनिङ र स्मार्टबार सुझाव स्वतः रोकिन्छ।
2. **व्यक्तिगत शब्दकोश Cloud Backup र Device Transfer बाट बाहिर:**
   - तपाईंको व्यक्तिगत शब्दकोश (`floris_user_dictionary`) Android को cloud backup र device-to-device transfer दुवैबाट बाहिर राखिएको छ ([`backup_rules.xml`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/res/xml/backup_rules.xml) र [`data_extraction_rules.xml`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/res/xml/data_extraction_rules.xml))।
   - पासवर्ड/PIN फिल्ड, Incognito मोड र OTP/PIN/भुक्तानी सङ्केत भएका फिल्डहरूमा व्यक्तिगत शब्दकोशका शब्द सुझावमा देखाइँदैनन्; स्थिर शब्दकोश र ट्रान्सलिटेरेसन भने सामान्य रूपमा चल्छन्।
   - `IME_FLAG_NO_PERSONALIZED_LEARNING` लागू भएका एपहरूमा (Incognito बन्द राखिएको भए पनि) सिकाइ, शब्द ब्लक र इमोजी प्रयोग इतिहास अद्यावधिक गरिँदैन।
3. **थिम/एक्सटेन्सन सुरक्षा (`ZipUtils`):**
   - `.flex` थिम वा एक्सटेन्सन आयात गर्दा Zip-Slip र Zip-Bomb आक्रमण रोक्ने कडा सीमाहरू लागू हुन्छन्।
4. **स्थानीय क्र्यास संवाद मात्र:**
   - एप क्र्यास भएमा पहिले तपाईं आफैँले प्राविधिक विवरण हेरेर चाहेमा मात्र कपी वा सेयर गर्न सक्नुहुन्छ - स्वतः केही अपलोड हुँदैन।

---

## भ्वाइस टाइपिङको सीमा (Offline Complete र Full संस्करणमा)

- **Strict Offline संस्करण** मा `RECORD_AUDIO` अनुमति नै हुँदैन र बोली चिन्ने मोडेल पनि छैन, त्यसैले यसले माइक्रोफोन खोल्न सक्दैन। यसमा न्युरल रोमनाइज्ड रूपान्तरणका लागि ONNX Runtime र रूपान्तरण मोडेल चाहिँ छन्; ती तपाईंले टाइप गरेका अक्षरमा फोनमै काम गर्छन् र तिनमा नेटवर्कको कोड छैन।
- **Offline Complete संस्करण** मा `RECORD_AUDIO` छ, `INTERNET` छैन। नेपाली बोली सँगै आउने Shrota Tiny v9 मोडेलले फोनमै चिन्छ। आवाज बोलुन्जेल मेमोरीमा मात्र रहन्छ; कहिल्यै सुरक्षित गरिँदैन र कतै पठाइँदैन।
- **Full संस्करण** मा Offline Complete का सबै कुरा छन्, र यसले आवाज तपाईंको फोनको Android स्पिच सेवामा पनि पठाउन सक्छ (अङ्ग्रेजी, र रोजेमा नेपाली)। त्यो सेवा छुट्टै एप हो; त्यसका आफ्नै गोपनीयता सर्त हुन्छन् र त्यसले नेटवर्क प्रयोग गर्न सक्छ।
- माइक्रोफोन भएका दुवै संस्करणमा माइक्रोफोन कुञ्जी थिचेपछि मात्र आवाज सुनिन्छ, र पासवर्ड फिल्डमा पुग्नासाथ तुरुन्त बन्द हुन्छ। पूरा विवरण [`PRIVACY.md`](https://github.com/Rajsitaula/akshar/blob/main/PRIVACY.md) मा छ।

---

## नैतिक सामुदायिक योगदान (Akshar Lab)

अक्षरले कहिल्यै लुकेको किबोर्ड ट्र्याकिङबाट शब्दकोश बनाउँदैन। **[Akshar Lab](Akshar-Lab)** वेबसाइटमा प्रयोगकर्ताले स्वेच्छाले पठाएका शब्दहरूमा स्पष्ट `CC0-1.0` सहमति, स्वचालित PII जाँच (इमेल/फोन/कार्ड नम्बर अस्वीकार), र मानव समीक्षकको स्वीकृतिपछि मात्र **[Akshar Corpus](Akshar-Corpus)** मा समावेश गरिन्छ।

---

## सुरक्षा वा गोपनीयता समस्या रिपोर्ट गर्ने तरिका

कुनै सुरक्षा वा गोपनीयता कमजोरी भेटिएमा सार्वजनिक Issues मा होइन, गोप्य रूपमा **[GitHub Security Advisories](https://github.com/Rajsitaula/akshar/security/advisories/new)** मार्फत रिपोर्ट गर्नुहोस्। थप विवरणका लागि **[Security](Security)** हेर्नुहोस्।
