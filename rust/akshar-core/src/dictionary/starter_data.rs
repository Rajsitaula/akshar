// Copyright (C) 2026 The Akshar Contributors
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
// http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

//! Built-in starter vocabulary, bigrams, trigrams, and English starter lists
//! mirrored verbatim from `NepaliLexiconData.kt`, `EnglishStarterWords.kt`,
//! and `EnglishCodeSwitchWords.kt`.

pub(crate) const FUNCTION_WORDS: &str = r#"
# Pronouns
म 980 ma
मलाई 900 malai malaai
मेरो 950 mero
मेरा 600 mera
मेरी 500 meri
हामी 900 hami haami
हामीलाई 650 hamilai
हाम्रो 900 hamro
हाम्रा 600 hamra
हाम्री 300 hamri
तिमी 880 timi
तिमीलाई 650 timilai
तिम्रो 850 timro
तिम्रा 500 timra
तिम्री 300 timri
तिमीहरू 500 timiharu
तँ 300 tan
तेरो 300 tero
तपाईं 920 tapai tapain tapaai tapaain tapaii tapaaii
तपाईंलाई 700 tapailai tapainlai
तपाईंको 800 tapaiko tapainko
तपाईंहरू 500 tapaiharu tapainharu
हजुर 800 hajur hjur
हजुरको 400 hajurko
हजुरलाई 350 hajurlai
ऊ 700 u uu
उनी 800 uni
उनको 750 unko
उनलाई 650 unlai
उनीहरू 700 uniharu
उनीहरूको 500 uniharuko
उनीहरूलाई 400 uniharulai
उसको 650 usko
उसलाई 600 uslai
उसले 550 usle
उहाँ 750 uha uhan
उहाँको 600 uhako uhanko
उहाँलाई 500 uhalai uhanlai
उहाँहरू 400 uhaharu uhanharu
मैले 800 maile
हामीले 600 hamile
तिमीले 600 timile
तपाईंले 650 tapaile tapainle
उनले 600 unle
यो 950 yo
त्यो 900 tyo
यी 600 yi
ती 600 ti
यस 700 yas
त्यस 650 tyas
यसको 650 yasko
त्यसको 600 tyasko
यसलाई 600 yaslai
त्यसलाई 550 tyaslai
यसले 500 yasle
त्यसले 500 tyasle
यहाँ 800 yaha yahan
त्यहाँ 780 tyaha tyahan
कहाँ 780 kaha kahan
जहाँ 600 jaha jahan
यता 500 yata
उता 450 uta
कता 500 kata
आफ्नो 750 aafno afno
आफ्ना 450 aafna afna
आफू 600 aafu afu
आफैं 500 aafai afai
आफ्नै 400 afnai aafnai
सबै 850 sabai
सबैलाई 500 sabailai
सबैको 450 sabaiko
सबैजना 350 sabaijana
दुवै 400 duwai
कोही 500 kohi
कसैले 300 kasaile
कसैको 250 kasaiko
केही 700 kehi
कुनै 650 kunai
अरू 650 aru
अरूको 300 aruko
अर्को 650 arko
अन्य 500 anya
प्रत्येक 450 pratyek
हरेक 500 harek
# Quantity and degree
धेरै 850 dherai
कम 550
बढी 550 badhi
थोरै 600 thorai
अलि 600 ali
अलिकति 450 alikati
एकदम 600 ekdam ekdum
साह्रै 450 sahrai sarai
निकै 450 nikai
झन् 400 jhan
अझै 600 ajhai
अझ 450 ajha
सबैभन्दा 500 sabaibhanda
भन्दा 650 bhanda
# Particles and conjunctions
पनि 950 pani
नि 600 ni
त 850 ta
न 500 na
र 980 ra
वा 600 wa va
अनि 750 ani
तर 800 tara
किनभने 650 kinabhane kinavane kinbhane
किनकि 550 kinaki
यदि 600 yadi
भने 750 bhane
भनेर 600 bhanera
भन्ने 700 bhanne
कि 700 ki
नै 750 nai
मात्र 750 matra
मात्रै 500 matrai
समेत 450 samet
है 500 hai
हगि 300 hagi
रे 400 re
क्यारे 250 kyare
नत्र 300 natra
अर्थात् 300 arthat
तसर्थ 250 tasartha
त्यसैले 450 tyasaile
यसैले 300 yasaile
त्यसपछि 450 tyaspachhi tyaspachi
यसपछि 300 yaspachhi
जब 400 jab
तब 300 tab
जसले 350 jasle
जसको 350 jasko
जुन 450 jun
यस्तो 600 yasto
त्यस्तो 550 tyasto
उस्तै 300 ustai
यस्तै 350 yastai
त्यस्तै 350 tyastai
जस्तो 700 jasto
जस्तै 650 jastai
जति 550 jati
यति 500 yati
त्यति 500 tyati
तथा 450 tatha
एवं 300 ebam evam
लगायत 300 lagayat
# Postpositions
को 950 ko
का 800 ka
की 700 kii
मा 950 maa
ले 900 le
लाई 900 lai
बाट 850 bata baata
देखि 700 dekhi
सम्म 700 samma
तिर 500 tira
सँग 800 sanga sang
सँगै 600 sangai
लागि 800 lagi
पछि 750 pachhi pachi
अघि 600 aghi
अगाडि 600 agadi
पछाडि 500 pachhadi pachadi
माथि 650 mathi
तल 600 tala
भित्र 600 bhitra
बाहिर 600 bahira
बीच 450 bich
बीचमा 450 bichma
बिना 450 bina
बारे 550 bare
बारेमा 550 barema
द्वारा 450 dwara
अनुसार 550 anusar
विरुद्ध 400 biruddha
प्रति 500 prati
बाहेक 300 bahek
अन्तर्गत 300 antargat
मार्फत 300 marphat marfat
बमोजिम 250 bamojim
सम्बन्धी 300 sambandhi
हरू 600 haru
पटक 400 patak
चोटि 300 choti
जना 450 jana
वटा 450 wata
ओटा 300 ota
# Copula and auxiliaries
हो 950 ho
होइन 850 hoina
हैन 600 haina
हुन् 600 hun
थिए 700 thiye
थियो 850 thiyo theyo
थिइन् 450 thiin
थिएँ 550 thien
छ 980 chha cha xa
छन् 900 chhan chan xan
छु 850 chhu chu xu
छौ 600 chhau chau xau
छौं 650 chhaun chaun
छिन् 450 chhin chin xin
छे 350 chhe che xe
छैन 900 chhaina chaina xaina
छैनन् 550 chhainan chainan
छैनौं 300 chhainau
हुन्छ 900 hunchha huncha hunxa
हुन्छु 300 hunchhu
हुँदैन 750 hudaina hundaina
हुँदै 350 hudai
हुनेछ 400 hunechha
हुनुहुन्छ 600 hunuhunchha hunuhuncha
हुनुभयो 350 hunubhayo
हुनुहोस् 350 hunuhos
हुन्थ्यो 350 hunthyo
भयो 900 bhayo vayo
भए 700 bhaye bhae
भएको 800 bhaeko bhayeko
भएका 500 bhaeka
भएर 550 bhaera
भएन 450 bhaena
भएनन् 250 bhaenan
भएपछि 350 bhaepachhi
भएकाले 300 bhaekale
भइसकेको 300 bhaisakeko
भइरहेको 350 bhairaheko
भई 450 bhaii
हुने 700 hune
हुन 700 huna
हुनु 600 hunu
हुनाले 250 hunale
होला 650 hola
होस् 550 hos
रहेछ 550 rahechha raichha
रहेको 600 raheko
रहेका 450 raheka
रहन्छ 450 rahanchha
रहे 400 rahe
रह्यो 450 rahyo
गरी 500 gari
"#;

pub(crate) const CONVERSATION_AND_PEOPLE: &str = r#"
# Greetings and courtesy
नमस्ते 960 namaste namastey namste namastay nmste
नमस्कार 850 namaskar namaskaar
धन्यवाद 900 dhanyabad dhanyawad dhanyabaad dhanyavad dhanyavaad dhnybd
माफ 550 maaf maf
माफी 500 maafi mafi
कृपया 650 kripaya kripya
स्वागत 600 swagat
शुभप्रभात 450 shubhaprabhat subhaprabhat
शुभरात्रि 400 shubharatri subharatri
शुभकामना 650 shubhakamana subhakamana shubhakamna
हार्दिक 350 hardik
बधाई 600 badhai
सञ्चै 620 sanchai sanxai
सन्चै 550
सञ्चो 400
आराम 500 aaram aram
ठीक 750 thik theek
ठिक 500
ठिकै 550 thikai thikhai
हस् 600 has hus huss
हवस् 300 hawas
अँ 400 aan
ल 650 la
लौ 450 lau
अरे 300 are
ओहो 400 oho
वाह 400 wah
भेटौंला 400 bhetaula bhetaunla
भेटौं 300 bhetau
फेरि 650 pheri feri
जय 400 jaya
शुभ 400 shubha subha
प्रभात 350 prabhat
रात्रि 350 ratri
मङ्गलमय 300 mangalamaya mangalmaya
खुसी 650 khusi khushi
दुःख 500 dukha dukkha
सुख 450 sukha
माया 700 maya
प्रेम 500 prem
थाहा 650 thaha thaa
ध्यान 350 dhyan dhyaan
# Family and people
साथी 750 sathi saathi
साथीहरू 500 sathiharu
दाइ 700 dai daai
दिदी 700 didi
बहिनी 600 bahini
भाइ 650 bhai
आमा 800 aama ama
बुवा 700 buwa buba
बाबा 500 baba
मामु 400 mamu
हजुरबुवा 400 hajurbuwa hajurba
हजुरआमा 400 hajuraama hajurama
छोरा 600 chhora
छोरी 600 chhori
श्रीमान् 450 shriman
श्रीमती 500 shrimati
दाजु 450 daju
भाउजू 350 bhauju
काका 450 kaka
काकी 400 kaki
मामा 450 mama
माइजू 250 maiju
फुपू 250 phupu
सानीमा 250 sanima
ठूलीआमा 250 thuliama
ठूलोबुवा 250 thulobuwa
परिवार 650 pariwar pariwaar
घरपरिवार 300 gharpariwar
नातेदार 300 natedar
दाजुभाइ 350 dajubhai
दिदीबहिनी 350 didibahini
मान्छे 750 manchhe manche
मानिस 600 manis
व्यक्ति 600 byakti vyakti
केटा 600 keta
केटी 600 keti
केटाकेटी 400 ketaketi
बच्चा 550 bachcha bachha
बालबालिका 450 balbalika
युवा 500 yuwa yuva
बूढा 300 budha
बूढी 250 budhi
महिला 600 mahila
पुरुष 500 purush
जनता 600 janata
नागरिक 550 nagarik
गुरु 450 guru
विद्यार्थी 650 bidyarthi vidyarthi
शिक्षक 600 shikshak sikshak
डाक्टर 550 daktar
नर्स 250 nars
किसान 500 kisan
मजदुर 400 majdur
व्यापारी 400 byapari
नेता 450 neta
मन्त्री 450 mantri
प्रधानमन्त्री 500 pradhanmantri
राष्ट्रपति 450 rashtrapati
सांसद 300 sansad
प्रहरी 450 prahari
सेना 400 sena
कर्मचारी 500 karmachari
लेखक 400 lekhak
कवि 400 kabi kavi
गायक 350 gayak
खेलाडी 400 kheladi
पाहुना 450 pahuna
छिमेकी 400 chhimeki
सर 400 sar
म्याडम 250 myadam
दाइभाइ 200 daibhai
"#;

pub(crate) const TIME_QUESTIONS_NUMBERS: &str = r#"
# Question words
के 950 ke k
कसरी 750 kasari
किन 800 kina
कहिले 650 kahile
कहिलेकाहीं 450 kahilekahi kahilekahin
कस्तो 800 kasto ksto
कुन 750 kun
कसको 450 kasko
कसलाई 450 kaslai
कति 750 kati
कत्ति 300 katti
# Time
आज 900 aaja aaj
भोलि 800 bholi
हिजो 750 hijo
पर्सि 400 parsi
अस्ति 400 asti
अहिले 850 ahile
अहिलेसम्म 400 ahilesamma
अब 800 aba ab
पहिले 700 pahile
पहिला 500 pahila
पछिल्लो 450 pachhillo
सधैं 650 sadhai sadhain
कहिल्यै 400 kahilyai
बिहान 650 bihana bihan
दिउँसो 550 diuso diunso
साँझ 550 sanjh saanjh
बेलुका 500 beluka
राति 600 rati raati
रात 500 raat rat
दिन 800 din
हप्ता 550 hapta
महिना 600 mahina
वर्ष 700 barsha warsha varsha
साल 600 saal sal
समय 750 samaya samay
बेला 550 bela
घण्टा 500 ghanta
मिनेट 450 minet
बजे 350 baje
बज्यो 350 bajyo
चाँडो 600 chado chando
ढिलो 550 dhilo
ढिला 450 dhila
छिटो 600 chhito chito
बिस्तारै 450 bistarai
तुरुन्त 450 turunta turunt
पुनः 300 punah puna
सायद 500 sayad
पक्कै 500 pakkai
पक्का 450 pakka
साँच्चै 500 sachchai saachchai sachai
वास्तवमा 400 wastawama
खासमा 350 khasma
प्रायः 350 prayah praya
धेरैजसो 300 dheraijaso
कहीं 300 kahin
राम्ररी 350 ramrari
एक्लै 350 eklai
नजिक 450 najik
टाढा 450 tadha
सुरु 450 suru shuru
बाँकी 550 baki banki baanki
जाम 350 jam jaam
यार 350 yar yaar
अन्त्य 300 antya
अन्तिम 400 antim
# Numbers
एक 750 ek
दुई 700 dui
तीन 600 tin teen
चार 600 char
पाँच 550 panch paanch
सात 500 sat saat
आठ 450 aath ath
नौ 450 nau
दस 500 das
एघार 300 eghar
बाह्र 300 bahra
तेह्र 250 tehra
चौध 250 chaudha
पन्ध्र 250 pandhra
सोह्र 250 sohra
सत्र 250 satra
अठार 250 athar
उन्नाइस 200 unnais
बीस 400 bis
पच्चीस 250 pachchis
तीस 300 tis
चालीस 300 chalis
पचास 350 pachas
साठी 250
सत्तरी 200 sattari
असी 200 asi
नब्बे 200 nabbe
सय 450 saya
हजार 500 hajar hajaar
लाख 450 lakh
करोड 400 karod
अर्ब 250 arba
पहिलो 600 pahilo
दोस्रो 500 dosro
तेस्रो 450 tesro
चौथो 350 chautho
पाँचौं 300 pachau
आधा 400 aadha adha
दोब्बर 200 dobbar
"#;

pub(crate) const BODY_FOOD_HOME: &str = r#"
# Body and health
टाउको 400 tauko
आँखा 500 aankha ankha
कान 400 kaan kan
नाक 400 naak nak
मुख 450 mukh
दाँत 350 daant dant
हात 550 haat hat
खुट्टा 450 khutta
पेट 450 pet
मुटु 350 mutu
मन 800 man
दिमाग 400 dimag
शरीर 500 sharir
कपाल 400 kapal
अनुहार 350 anuhar
स्वास्थ्य 600 swasthya
रोग 450 rog
बिरामी 500 birami
अस्पताल 550 aspatal
औषधि 500 aushadhi ausadhi
उपचार 450 upachar
ज्वरो 400 jwaro
दुख्छ 400 dukhchha dukhcha
थकाइ 300 thakai
निद्रा 400 nidra
भोक 450 bhok
तिर्खा 350 tirkha
भोकाएको 300 bhokaeko
पीडा 350 pida
चोट 300 chot
# Food and kitchen
खाना 850 khana khaana
भात 700 bhat bhaat
दाल 600 dal daal
तरकारी 600 tarkari
अचार 400 achar
रोटी 500 roti
मासु 500 masu
कुखुरा 400 kukhura
माछा 450 machha macha
अण्डा 400 anda
दूध 500 dudh doodh
दही 450 dahi
घिउ 300 ghiu
चिया 650 chiya
कफी 350 kafi
पानी 850 pani paani
चिनी 400 chini
नुन 400 nun
तेल 400 tel
मह 250 maha
फलफूल 400 phalphul falful
स्याउ 350 syau
केरा 350 kera
सुन्तला 350 suntala
आँप 300 aanp
आलु 400 aalu alu
प्याज 350 pyaj
लसुन 300 lasun
अदुवा 300 aduwa
गोलभेडा 300 golbheda
काउली 250 kauli
साग 300 saag sag
मकै 300 makai
गहुँ 300 gahun
चामल 450 chamal
पीठो 250 pitho
मोमो 500 momo
चाउचाउ 400 chauchau
खाजा 500 khaja
नास्ता 350 nasta
मिठो 550 mitho
अमिलो 250 amilo
पिरो 300 piro
गुलियो 300 guliyo
तीतो 200 tito
भान्सा 300 bhansa
भाँडा 250
# Home and everyday objects
घर 900 ghar
कोठा 500 kotha
बत्ती 450 batti
ढोका 400 dhoka
झ्याल 350 jhyal
छत 300 chhat
आँगन 300 aangan
किताब 600 kitab kitaab
पुस्तक 500 pustak
कापी 350 kapi
कलम 400 kalam
झोला 300 jhola
लुगा 500 luga
जुत्ता 350 jutta
टोपी 300 topi
कपडा 400 kapada
पैसा 750 paisa
रुपैयाँ 600 rupaiya rupaiyan rupiya
सामान 450 saman
गाडी 550 gadi
बस 650 bas
मोटरसाइकल 300 motorsaikal
साइकल 300 saikal
हवाईजहाज 350 hawaijahaj
जहाज 250 jahaj
रेल 250 rel
टिकट 300 tikat
सवारी 300 sawari
चीज 400 chij
तरिका 350 tarika
उपाय 300 upaya
कारण 450 karan
कारणले 300 karanle
भाग 350 bhag
हिस्सा 250 hissa
आवाज 300 aawaj awaj
शब्द 400 shabda sabda
वाक्य 300 wakya bakya
अक्षर 350 akshar
लिपि 250 lipi
देवनागरी 250 devanagari
खबर 400 khabar
खेल 400 khel
फुटबल 300 phutbal futbal
क्रिकेट 300 kriket
जित 300 jit
हार 300 har
टोली 300 toli
खेलकुद 300 khelkud
यात्रा 400 yatra
उपहार 300 upahar
काम 850 kaam kam
बिदा 400 bida
छुट्टी 350 chhutti
"#;

pub(crate) const NATURE_PLACES_OBJECTS: &str = r#"
# Settlements and places
गाउँ 650 gaun gau
सहर 600 sahar shahar
बजार 600 bajar bazar
पसल 500 pasal
होटल 450 hotal
बाटो 600 bato
सडक 500 sadak
पुल 350 pul
विद्यालय 550 bidyalaya vidyalaya
विश्वविद्यालय 500 bishwabidyalaya vishwavidyalaya
कलेज 400 kalej
स्कुल 450 skul
अफिस 350 afis
कार्यालय 550 karyalaya
मन्दिर 500 mandir
गुम्बा 300 gumba
चर्च 200
मस्जिद 200 masjid
पुस्तकालय 450 pustakalaya pustakalay
कारखाना 400 karkhana
पाठशाला 300 pathshala pathsala
देश 800 desh
संसार 500 sansar
विश्व 500 bishwa vishwa
दुनिया 400 duniya
ठाउँ 600 thau thaun
क्षेत्र 600 kshetra chhetra
प्रदेश 650 pradesh
जिल्ला 600 jilla
नगरपालिका 500 nagarpalika
गाउँपालिका 450 gaunpalika
महानगरपालिका 400 mahanagarpalika
उपमहानगरपालिका 250 upamahanagarpalika
वडा 450 wada
टोल 300 tol
तह 300 taha
# Nature and weather
आकाश 500 aakash akash
घाम 450 gham
जून 350 joon
तारा 350 tara
बादल 350 badal
वर्षा 400
हावा 450 hawa
हिउँ 350 hiun
हिमाल 600 himal
पहाड 500 pahad
तराई 450 tarai
डाँडा 350 danda
नदी 500 nadi
खोला 450 khola
ताल 350 tal
समुद्र 350 samudra
जङ्गल 400 jangal
वन 350 ban
रूख 400 rukh
फूल 450 phul ful
पात 250 paat
माटो 350 mato
ढुङ्गा 350 dhunga
आगो 350 aago
प्रकृति 450 prakriti
वातावरण 450 watawaran batabaran
मौसम 450 mausam
जाडो 400 jaado jado
गर्मी 400 garmi
चिसो 400 chiso
तातो 400 tato
# Animals and national symbols
कुकुर 450 kukur
बिरालो 400 biralo
गाई 400 gai
भैंसी 300 bhainsi
बाख्रा 300 bakhra
घोडा 300 ghoda
हात्ती 300 hatti
बाघ 300 bagh
चरा 350 chara
सर्प 250 sarpa sarp
बाँदर 250 bandar
याक 200 yak
गैंडा 250 gainda
डाँफे 250 daphe danfe
लालीगुराँस 300 laliguras
झन्डा 300 jhanda
# Frequent inflected nouns
नेपालमा 400 nepalma
नेपालको 400 nepalko
घरमा 500 gharma
घरको 400 gharko
देशको 400 deshko
देशमा 350 deshma
आजको 350 aajako aajko
भोलिको 300 bholiko
अफिसमा 300 afisma
स्कुलमा 300 skulma
काठमाडौंमा 350 kathmanduma
बाटोमा 250 batoma
कामको 250 kaamko
समयमा 300 samayama
मनमा 250 manma
# Names of deities and common given names
राम 300 ram
सीता 250 sita
कृष्ण 300 krishna krishn
शिव 300 shiva shiv
विष्णु 250 bishnu vishnu
गणेश 250 ganesh
लक्ष्मी 250 laxmi lakshmi
सरस्वती 250 saraswati
दुर्गा 250 durga
"#;

pub(crate) const ADJECTIVES_FEELINGS: &str = r#"
राम्रो 900 ramro raamro
नराम्रो 500 naramro
ठूलो 700 thulo
सानो 700 sano
नयाँ 700 naya nayan
पुरानो 550 purano
लामो 450 lamo
छोटो 450 chhoto
अग्लो 300 aglo
होचो 200 hocho
मोटो 350 moto
पातलो 300 patalo
सजिलो 550 sajilo
गाह्रो 550 garho gahro
कठिन 400 kathin
सरल 400 saral
सफा 450 safa
फोहोर 350 phohor fohor
सुन्दर 550 sundar
राम्री 400 ramri
महँगो 450 mahango
सस्तो 450 sasto
दुःखी 350 dukhi
रिसाएको 300 risaeko
थकित 300 thakit
व्यस्त 450 byasta vyasta
खाली 450 khali
पूरा 500 pura
पूर्ण 450 purna
सही 600 sahi
गलत 500 galat
साँचो 350
जरुरी 450 jaruri
आवश्यक 500 aawashyak awashyak
महत्त्वपूर्ण 500 mahattwapurna mahatwapurna mahatvapurna
मुख्य 500 mukhya
विशेष 450 bishesh vishesh
सामान्य 450 samanya
साधारण 400 sadharan
नेपाली 850 nepali
अंग्रेजी 550 angreji angrezi
हिन्दी 350 hindi
स्थानीय 450 sthaniya
राष्ट्रिय 550 rashtriya rastriya
अन्तर्राष्ट्रिय 450 antarrashtriya antarashtriya
सरकारी 500 sarkari
निजी 400 niji
सामाजिक 450 samajik
आर्थिक 450 aarthik arthik
राजनीतिक 450 rajnitik
सांस्कृतिक 400 sanskritik
धार्मिक 350 dharmik
ऐतिहासिक 350 aitihasik
प्राकृतिक 350 prakritik
वैज्ञानिक 300 baigyanik vaigyanik
आधुनिक 350 aadhunik adhunik
परम्परागत 300 paramparagat
शैक्षिक 300 shaikshik
स्वस्थ 300 swastha
बलियो 350 baliyo
कमजोर 350 kamjor
धनी 300 dhani
गरिब 400 garib
इमानदार 300 imandar
मिहिनेती 300 mihineti
बुद्धिमान 250 buddhiman
चलाख 200 chalakh
प्यारो 450 pyaro
प्यारी 300 pyari
सुरक्षित 400 surakshit
खतरनाक 300 khatarnak
खतरा 450 khatra khatara
उज्यालो 300 ujyalo
अँध्यारो 300 andhyaro
सेतो 350 seto
कालो 400 kalo
रातो 400 rato
निलो 350 nilo
हरियो 350 hariyo
पहेंलो 300 pahelo
खैरो 250 khairo
गुलाबी 250 gulabi
उत्कृष्ट 350 utkrishta utkrista
सफल 450 saphal safal
असफल 250 asaphal
स्वतन्त्र 450 swatantra
शान्त 350 shanta
शान्ति 500 shanti santi
रमाइलो 500 ramailo
मज्जा 400 majja
मजा 300 maja
दिक्क 250 dikka
रिस 300 ris
डर 350 dar
रहर 250 rahar
इच्छा 350 ichchha ichha
चाहना 300 chahana
मनपर्ने 300 manparne
"#;

pub(crate) const CORE_VERBS: &str = r#"
# गर्नु (do)
गर्नु 700 garnu
गर्न 750 garna
गर्छु 750 garchhu garchu garxu
गर्छ 750 garchha garcha garxa
गर्छन् 600 garchhan garchan
गर्छौ 450 garchhau
गर्छौं 450 garchhaun
गर्दै 500 gardai
गर्दैछ 400 gardaichha
गर्दैछु 350 gardaichhu
गर्दिनँ 400 gardina
गर्दैन 550 gardaina
गर्दैनन् 300 gardainan
गरेँ 500 garen
गर्~यो 750 garyo
गरे 600 gare
गरिन् 400 garin
गर्~यौ 350 garyau
गर्~यौं 300 garyaun
गरेको 750 gareko
गरेका 550 gareka
गरेकी 400 gareki
गरेकाले 250 garekale
गर्ने 750 garne
गर्नेछ 400 garnechha
गर्नेछु 350 garnechhu
गर्नेछौं 250 garnechhaun
गर्नुहोस् 700 garnuhos garnuhosh
गर्नुहुन्छ 450 garnuhunchha
गर्नुभयो 500 garnubhayo
गर्नुभएको 400 garnubhaeko
गरिदिनु 400 garidinu
गरिदिनुहोस् 450 garidinuhos
गरिदिनुस् 300 garidinus
गरिदियो 350 garidiyo
गरिदिन्छु 300 garidinchhu
गर्नुपर्छ 600 garnuparchha garnuparcha garnuparxa
गर्नुपर्ने 450 garnuparne
गर्नुपर्~यो 350 garnuparyo
गर्नसक्छ 300 garnasakchha
गरौं 400 garaun garau
गर 450 gara
गरेर 650 garera
गरिन्छ 500 garinchha
गरिएको 500 garieko
गरियो 400 gariyo
गर्दा 500 garda
# जानु (go)
जानु 600 janu jaanu
जान 650 jaana jana
जान्छु 750 janchhu janchu janxu jaanchhu jaanchu
जान्छ 650 janchha jancha
जान्छन् 450 janchhan
जान्छौ 350 janchhau
जान्छौं 300 janchhaun
जाँदै 400 jadai jaandai
जाँदैन 400 jadaina
जाँदिनँ 300 jadina
गएँ 500 gaen
गयो 650 gayo
गए 550 gaye gae
गइन् 350 gain
गएको 600 gaeko gayeko
गएका 400 gaeka
जाने 550 jane
जानेछु 300 janechhu
जानुहोस् 450 januhos
जानुहुन्छ 400 januhunchha januhuncha
जानुभयो 400 janubhayo
गएर 450 gaera gayera
जाऊ 300 jau
जाऊँ 350 jaun
जाऔं 300 jaaun
जानुपर्छ 400 januparchha
# आउनु (come)
आउनु 550 aaunu aunu
आउन 600 aauna auna
आउँछु 600 aauchhu aunchhu aauchu auchu aunchu
आउँछ 600 aauchha aunchha auchha aucha
आउँछन् 400 aauchhan
आउँदै 400 aaudai
आउँदैन 400 aaudaina audaina
आएँ 400 aaen
आयो 650 aayo ayo
आए 500 aaye aae
आइन् 300 aain
आएको 600 aaeko aayeko
आएका 400 aaeka
आएर 400 aaera aayera
आउने 550 aaune aune
आउनुहोस् 500 aaunuhos aunuhos
आउनुभयो 400 aaunubhayo
आउनुहुन्छ 350 aaunuhunchha
आऊ 300 aau
आइपुग्यो 300 aaipugyo
# खानु (eat)
खानु 450 khanu
खान 550
खान्छु 550 khanchhu khanchu khanxu
खान्छ 450 khanchha
खान्छन् 300 khanchhan
खाँदै 300 khadai
खाँदिनँ 250 khadina
खाएँ 400 khaen
खायो 450 khayo
खाए 350 khaye
खाएको 450 khaeko khayeko
खाएर 400 khaera khayera
खाने 500 khane
खानुहोस् 450 khanuhos
खानुहुन्छ 350 khanuhunchha khanuhuncha
खानुभयो 400 khanubhayo
खाऊ 250 khau
खाऊँ 300 khaun
# बस्नु (sit, stay)
बस्नु 350 basnu
बस्न 400 basna
बस्छु 400 baschhu baschu
बस्छ 350 baschha
बस्नुहोस् 450 basnuhos
बस्यो 300 basyo
बसेको 400 baseko
बस्ने 400 basne
# भन्नु (say)
भन्नु 350 bhannu
भन्न 400 bhanna
भन्छु 400 bhanchhu
भन्छ 500 bhanchha bhancha
भन्छन् 450 bhanchhan
भन्यो 450 bhanyo
भनेको 550 bhaneko
भन्नुभयो 450 bhannubhayo
भन्नुहोस् 400 bhannuhos
भनिन् 300 bhanin
भनिन्छ 400 bhaninchha
भन्दै 450 bhandai
भनाइ 300 bhanai
# दिनु (give)
दिनु 400 dinu
दिन्छु 400 dinchhu
दिन्छ 400 dinchha
दियो 450 diyo
दिएँ 300 dien
दिएको 450 dieko
दिने 450 dine
दिनुहोस् 500 dinuhos
दिनुभयो 350 dinubhayo
दिँदै 250 didai
दिनुस् 300 dinus
# लिनु (take)
लिनु 350 linu
लिन 400 lina
लिन्छु 350 linchhu
लिन्छ 350 linchha
लियो 400 liyo
लिएको 400 lieko
लिने 400 line
लिनुहोस् 400 linuhos
लिएर 400 liera
"#;

pub(crate) const COMMON_VERBS: &str = r#"
# हेर्नु (look)
हेर्नु 350 hernu
हेर्न 450 herna
हेर्छु 400 herchhu
हेर्छ 300 herchha
हेर्~यो 300 heryo
हेरेको 350 hereko
हेर्नुहोस् 450 hernuhos
हेर 300 hera
हेरौं 200 heraun
हेर्दै 300 herdai
# सुन्नु (listen)
सुन्नु 300 sunnu
सुन्न 350 sunna
सुन्छु 300 sunchhu
सुन्यो 300 sunyo
सुनेको 350 suneko
सुन्नुहोस् 350 sunnuhos
# बोल्नु (speak)
बोल्नु 300 bolnu
बोल्न 400 bolna
बोल्छु 350 bolchhu
बोल्छ 300 bolchha
बोल्यो 300 bolyo
बोलेको 350 boleko
बोल्नुहोस् 300 bolnuhos
बोल्दै 300 boldai
# पढ्नु (read, study)
पढ्नु 400 padhnu
पढ्न 450 padhna
पढ्छु 400 padhchhu padchu
पढ्छ 350 padhchha
पढ्यो 300 padhyo
पढेको 400 padheko
पढ्ने 400 padhne
पढ्दै 300 padhdai
पढाइ 400 padhai
पढ्नुहोस् 300 padhnuhos
# लेख्नु (write)
लेख्नु 350 lekhnu
लेख्न 400 lekhna
लेख्छु 350 lekhchhu
लेख्यो 300 lekhyo
लेखेको 400 lekheko
लेख्ने 350 lekhne
लेख 400 lekh
लेखिएको 300 lekhieko
लेख्नुहोस् 300 lekhnuhos
# सिक्नु (learn)
सिक्नु 300 siknu
सिक्न 400 sikna
सिक्छु 300 sikchhu
सिकेको 300 sikeko
सिकाइ 300 sikai
सिकाउँछु 200 sikauchhu
# बुझ्नु (understand)
बुझ्नु 300 bujhnu
बुझ्न 350 bujhna
बुझ्छु 350 bujhchhu bujhchu
बुझेँ 300 bujhen
बुझ्यो 300 bujhyo
बुझेको 350 bujheko
बुझिनँ 300 bujhina
बुझ्दिनँ 250 bujhdina
बुझाउन 250 bujhauna
# चाहनु (want), सक्नु (can), पाउनु (get)
चाहनु 350 chahanu
चाहन्छु 500 chahanchhu chahanchu
चाहन्छ 400 chahanchha
चाहनुहुन्छ 350 chahanuhunchha
चाहेको 350 chaheko
चाहियो 400 chahiyo
चाहिन्छ 700 chahinchha chahincha chahinxa
चाहिँदैन 350 chahidaina
चाहिने 350 chahine
सक्छु 450 sakchhu sakchu
सक्छ 500 sakchha sakcha
सक्छन् 350 sakchhan
सक्दिनँ 300 sakdina
सक्दैन 400 sakdaina
सक्यो 350 sakyo
सकेन 300 sakena
सकेको 350 sakeko
सकिँदैन 250 sakidaina
सक्ने 400 sakne
सकियो 300 sakiyo
सकिन्छ 500 sakinchha
हुनसक्छ 400 hunasakchha hunsakchha
पाउनु 300 paunu
पाउन 350 pauna
पाउँछु 300 pauchhu
पाउँछ 300 pauchha
पायो 400 payo
पाएँ 300 paen
पाएको 400 paeko
पाउने 350 paune
# पर्नु (have to, fall), लाग्नु (feel, seem)
पर्नु 350 parnu
पर्छ 700 parchha parcha
पर्दैन 500 pardaina
पर्~यो 500 paryo
पर्ने 450 parne
लाग्नु 350 lagnu
लाग्छ 550 lagchha lagcha
लाग्यो 500 lagyo
लागेको 400 lageko
लाग्दैन 300 lagdaina
लाग्ने 300 lagne
# राख्नु, ल्याउनु, पठाउनु
राख्नु 300 rakhnu
राख्न 350 rakhna
राख्छु 300 rakhchhu
राख्यो 300 rakhyo
राखेको 350 rakheko
राख्नुहोस् 350 rakhnuhos
राख 250 rakha
ल्याउनु 300 lyaunu
ल्याउन 300 lyauna
ल्याउँछु 250 lyauchhu
ल्यायो 300 lyayo
ल्याएको 300 lyaeko
ल्याउनुहोस् 300 lyaunuhos
पठाउनु 300 pathaunu
पठाउन 350 pathauna
पठाउँछु 300 pathauchhu
पठायो 300 pathayo
पठाएको 350 pathaeko
पठाऊ 400 pathau pathaau
पठाइदिनुहोस् 300 pathaidinuhos
पठाइदिनु 250 pathaidinu
"#;

pub(crate) const MORE_VERBS: &str = r#"
खेल्नु 250 khelnu
खेल्न 300 khelna
खेल्छु 250 khelchhu
खेलेको 250 kheleko
सुत्नु 250 sutnu
सुत्न 300 sutna
सुत्छु 250 sutchhu
सुतेको 250 suteko
उठ्नु 250 uthnu
उठ्न 250 uthna
उठ्छु 200 uthchhu
उठ्यो 250 uthyo
उठेको 200 utheko
हिँड्नु 250 hidnu
हिँड्न 300 hidna
हिँड्छु 200 hidchhu
हिँड्दै 200 hiddai
किन्नु 250 kinnu
किन्न 350 kinna
किन्छु 300 kinchhu
किन्यो 250 kinyo
किनेको 300 kineko
बेच्न 300 bechna
बेचेको 250 becheko
बनाउनु 300 banaunu
बनाउन 400 banauna
बनाउँछु 250 banauchhu
बनायो 350 banayo
बनाएको 400 banaeko
बनाउने 300 banaune
चलाउन 300 chalauna
चलाउँछु 200 chalauchhu
चलाएको 250 chalaeko
सोध्न 300 sodhna
सोध्छु 250 sodhchhu
सोध्यो 250 sodhyo
सोधेको 250 sodheko
सोध्नुहोस् 250 sodhnuhos
भेट्न 350 bhetna
भेट्छु 250 bhetchhu
भेट्यो 250 bhetyo
भेटेको 250 bheteko
भेट 400 bhet
भेटघाट 300 bhetghat
सम्झनु 250 samjhanu
सम्झन्छु 250 samjhanchhu
सम्झना 350 samjhana
बिर्सनु 200 birsanu
बिर्सेँ 250 birsen
बिर्सियो 250 birsiyo
माग्न 250 magna
माग्छु 200 magchhu
मागेको 250 mageko
पिउनु 300 piunu
पिउन 250 piuna
पिउने 450 piune
पिउनुहोस् 350 piunuhos
पिउँछु 250 piuchhu
पियो 200 piyo
पिएको 200 pieko
धुन 200 dhuna
धुन्छु 200 dhunchhu
रुन 200 runa
रोयो 200 royo
हाँस्न 200 hasna
हाँसो 300 haso
फर्कन 300 pharkana farkana
फर्केँ 250 pharken
फर्कियो 250 pharkiyo
फर्केको 250 pharkeko
पुग्न 300 pugna
पुग्छु 250 pugchhu
पुग्यो 400 pugyo
पुगेको 350 pugeko
पुगेँ 250 pugen
छोड्न 250 chhodna
छोड्यो 250 chhodyo
छोडेको 250 chhodeko
छोड 200 chhoda
खोल्न 250 kholna
खोल्यो 200 kholyo
खोलेको 200 kholeko
खोल्नुहोस् 250 kholnuhos
पर्खनुहोस् 300 parkhanuhos
पर्ख 250 parkha
सोच्न 250 sochna
सोच्छु 250 sochchhu sochchu
सोचेको 300 socheko
सोच 300 soch
मिल्नु 300 milnu
मिल्छ 350 milchha
मिलेको 300 mileko
मिलाउनु 250 milaunu
बाँच्न 200 banchna
मर्~यो 200 maryo
चिन्नु 200 chinnu
चिन्छु 250 chinchhu
चिनेको 250 chineko
जान्दछु 250 jandachhu
जान्दिनँ 250 jandina
जानेको 250 janeko
बताउनु 250 bataunu
बताउँछु 250 batauchhu
बतायो 300 batayo
बताउनुहोस् 300 bataunuhos
देखाउनु 250 dekhaunu
देखायो 250 dekhayo
देखाउनुहोस् 250 dekhaunuhos
देख्नु 350 dekhnu
देख्छु 250 dekhchhu
देख्यो 250 dekhyo
देखेको 300 dekheko
देखिन्छ 400 dekhinchha
बढ्यो 300 badhyo
बढेको 300 badheko
घट्यो 250 ghatyo
थाल्यो 250 thalyo
जित्यो 250 jityo
हार्~यो 200 haryo
कमाउन 250 kamauna
तिर्न 250 tirna
बचाउन 250 bachauna
चढ्न 200 chadhna
झर्~यो 200 jharyo
नुहाउन 200 nuhauna
लगाउन 250 lagauna
लगायो 200 lagayo
पुर्~याउन 250 puryauna
गराउन 250 garauna
घुम्न 350 ghumna
घुम्नु 250 ghumnu
कुर्नु 200 kurnu
कुर्छु 200 kurchhu
बोलाउनुहोस् 250 bolaunuhos
पकाउनु 200 pakaunu
पकाएको 200 pakaeko
प्रयास 400 prayas
कोसिस 350 kosis koshish
"#;

pub(crate) const ADMINISTRATION: &str = r#"
सरकार 650 sarkar
संविधान 450 sambidhan samvidhan
कानुन 450 kanun
ऐन 350 ain
नियम 450 niyam
नियमावली 250 niyamawali
नीति 450 niti
योजना 550 yojana
कार्यक्रम 650 karyakram karyakraam karyakaram
कार्य 500 karya
विकास 600 bikas vikas
निर्माण 400 nirman
व्यवस्था 450 byawastha vyavastha
व्यवस्थापन 400 byawasthapan
प्रशासन 400 prashasan
मन्त्रालय 400 mantralaya
विभाग 400 bibhag vibhag
निकाय 300 nikaya
संस्था 450 sanstha
संघ 450 sangh
संघीय 400 sanghiya
चुनाव 450 chunav chunaw
निर्वाचन 450 nirwachan nirvachan
मतदान 350 matdan
मत 350 mat
दल 350
पार्टी 350 parti
लोकतन्त्र 400 loktantra
गणतन्त्र 350 ganatantra
संसद 400 sansad
अदालत 400 adalat
न्याय 400 nyaya
अधिकार 450 adhikar
कर्तव्य 400 kartabya kartavya
स्वतन्त्रता 500 swatantrata swatantrataa swotantrata
समानता 350 samanata
सुरक्षा 450 suraksha
रक्षा 400 raksha
क्षमा 450 kshama
क्षण 350 kshan
क्षमता 400 kshamata kshamta
क्षति 350 kshati
क्षय 250 kshaya
क्षत्री 250 kshatri
क्षितिज 250 kshitij
पक्ष 400 paksha
अपेक्षा 350 apeksha
प्रतीक्षा 350 pratiksha
समीक्षा 300 samiksha
दक्षिण 400 dakshin
समाज 500 samaj
समाचार 550 samachar
सूचना 500 suchana
जानकारी 550 jankari jaankari
विज्ञप्ति 300 bigyapti
पत्र 400 patra
पत्रिका 300 patrika
निवेदन 400 nibedan nivedan
आवेदन 350 aawedan
फारम 350 pharam faram
प्रमाणपत्र 350 pramanpatra
नागरिकता 450 nagarikta
राहदानी 300 rahadani
अनुरोध 350 anurodh
आग्रह 300 aagraha
आदरणीय 300 aadaraniya
महोदय 300 mahoday mahodaya
प्रिय 400 priya
सम्माननीय 200 sammananiya
उल्लेख 300 ullekh
उल्लिखित 200 ullikhit
अनुसूची 200 anusuchi
दफा 250 dapha dafa
मिति 400 miti
संवत् 250 sambat
गते 300 gate
बैठक 450 baithak
छलफल 400 chhalphal chalfal
निर्णय 450 nirnaya
प्रस्ताव 350 prastav
सम्झौता 350 samjhauta
सहयोग 500 sahayog
सहमति 300 sahamati
बजेट 350 bajet
कर 350 kar
राजस्व 300 rajaswa
अर्थतन्त्र 300 arthatantra
उद्योग 350 udyog
व्यापार 400 byapar
व्यवसाय 400 byawasaya
बैंक 450 baink
ऋण 300 rin
बचत 300 bachat
लगानी 350 lagani
रोजगार 400 rojgar
रोजगारी 350 rojgari
बेरोजगार 250 berojgar
तलब 350 talab
आम्दानी 300 aamdani
खर्च 400 kharcha
मूल्य 400 mulya
भाउ 300 bhau
कृषि 450 krishi
पर्यटन 400 paryatan
पर्यटक 350 paryatak
यातायात 350 yatayat
सञ्चार 350 sanchar
जनसंख्या 350 jansankhya
विपद् 300 bipad
भूकम्प 400 bhukampa bhukamp
बाढी 350 badhi
पहिरो 350 pahiro
दुर्घटना 350 durghatana
उद्धार 250 uddhar
राहत 300 rahat
परिवर्तन 400 pariwartan
सुधार 400 sudhar
प्रगति 350 pragati
समृद्धि 400 samriddhi samridhi
राजधानी 450 rajdhani raajdhani
उन्नति 300 unnati
लक्ष्य 350 lakshya
उद्देश्य 400 uddeshya
परिणाम 350 parinam
प्रभाव 350 prabhav prabhaw
महत्त्व 350 mahattwa mahatwa
अवसर 400 awasar avasar
चुनौती 350 chunauti
प्रतिवेदन 300 pratibedan
विवरण 350 biwaran
तथ्याङ्क 300 tathyanka
संख्या 400 sankhya
प्रतिशत 350 pratishat
दर 300 dar
अवस्था 400 awastha
स्थिति 450 sthiti
घटना 400 ghatana
सम्बन्ध 400 sambandha
सम्बन्धमा 300 sambandhama
सम्पर्क 400 samparka
ठेगाना 400 thegana
नाम 850 naam nam
थर 300 thar
उमेर 350 umer
जन्म 350 janma
जन्मदिन 400 janmadin
जन्मदिनको 300 janmadinko
विवाह 400 bibaha vivah
बिहे 400 bihe
राष्ट्र 400 rashtra
राष्ट्रियता 300 rashtriyata
प्रतिनिधि 300 pratinidhi
प्रतिनिधित्व 250 pratinidhitwa pratinidhitva
जिम्मेवारी 400 jimmewari jimmebari
"#;

pub(crate) const EDUCATION_SOCIETY_TECH: &str = r#"
परीक्षा 500 pariksha
नतिजा 400 natija
कक्षा 450 kaksha
विषय 500 bishaya vishaya
पाठ 400 path
पाठ्यक्रम 300 pathyakram
शिक्षा 650 shiksha siksha sikshya
अध्ययन 400 adhyayan
अनुसन्धान 400 anusandhan
ज्ञान 450 gyan gyaan
विज्ञान 450 bigyan vigyan
प्रविधि 450 prabidhi pravidhi
कम्प्युटर 400 kampyutar
इन्टरनेट 350 intarnet
मोबाइल 450 mobail
फोन 450 fon
फोटो 350 foto
भिडियो 350 bhidiyo
म्यासेज 300 myasej
नम्बर 400 nambar
सञ्जाल 300 sanjal
टेलिभिजन 250 telibhijan
रेडियो 250 rediyo
किबोर्ड 200 kibord
प्रयोग 500 prayog
प्रयोगकर्ता 300 prayogkarta
उपयोग 350 upayog
सेवा 500 sewa seva
सुविधा 400 subidha suvidha
समस्या 600 samasya
समाधान 450 samadhan
प्रश्न 500 prashna prasna
उत्तर 500 uttar
जवाफ 450 jawaf jawab
कुरा 750 kura
कुराकानी 450 kurakani
अर्थ 400 artha
गणित 300 ganit
इतिहास 400 itihas
भूगोल 250 bhugol
अर्थशास्त्र 250 arthashastra
समाजशास्त्र 200 samajshastra
दर्शन 300 darshan
स्वास्थ्यकर्मी 200 swasthyakarmi
"#;

pub(crate) const LITERARY_CULTURE_CALENDAR: &str = r#"
# Literature, culture, abstract
भाषा 550 bhasha bhasa
साहित्य 500 sahitya saahitya sahity
कविता 450 kabita kavita
कथा 450 katha
उपन्यास 300 upanyas
गीत 450 geet git
संगीत 350 sangit sangeet
नाटक 300 natak
चलचित्र 300 chalchitra
फिल्म 350 philm
कला 350 kala
विचार 450 bichar vichar
भावना 400 bhawana bhavana
अनुभव 400 anubhav anubhaw
आशा 400 aasha asha
विश्वास 450 biswas vishwas bishwas
सपना 400 sapana sapna
जीवन 550 jiwan jeevan jiban
मृत्यु 300 mrityu
सत्य 350 satya
झूट 250 jhut
इज्जत 250 ijjat
सम्मान 350 samman
गौरव 300 gaurav
दृष्टिकोण 300 drishtikon drishtikona
दृष्टि 250 drishti
सिर्जना 300 sirjana
रचना 300 rachana
प्रज्ञा 200 pragya
श्रद्धाञ्जली 250 shraddhanjali
संस्कृति 450 sanskriti
परम्परा 350 parampara
सङ्ग्रह 250 sangraha sangrah
सङ्घर्ष 300 sangharsha sangharsh
शृङ्खला 200 shrinkhala
चाड 400 chad
पर्व 350 parwa parva
दसैं 450 dashain dasain
तिहार 450 tihar
तीज 350 teej tij
शिवरात्रि 350 shivaratri shivaratrii sibaratri
छठ 250 chhath
होली 300 holi
लोसार 250 losar
बुद्ध 300 buddha
भगवान् 400 bhagawan bhagwan
धर्म 400 dharma
# Calendar: Bikram Sambat months and weekdays
बैशाख 300 baishakh
जेठ 250 jeth
असार 250 asar
साउन 250 saun
भदौ 250 bhadau
असोज 250 asoj
कात्तिक 250 kattik
मंसिर 250 mansir
पुस 250 pus
माघ 250 magh
फागुन 250 phagun fagun
चैत 250 chait
आइतबार 300 aaitabar aitabar
सोमबार 300 sombar
मङ्गलबार 300 mangalbar
बुधबार 300 budhbar
बिहीबार 300 bihibar
शुक्रबार 300 shukrabar sukrabar
शनिबार 300 shanibar sanibar
"#;

pub(crate) const NEPAL_GEOGRAPHY: &str = r#"
नेपाल 950 nepal nepaal
# Provinces
कोशी 400 koshi kosi
मधेश 400 madhesh madhes
बागमती 400 bagmati
गण्डकी 400 gandaki
लुम्बिनी 450 lumbini
कर्णाली 400 karnali
सुदूरपश्चिम 400 sudurpashchim sudurpaschim
# Districts
ताप्लेजुङ 250 taplejung
पाँचथर 250 panchthar
इलाम 300 ilam
झापा 350 jhapa
मोरङ 350 morang
सुनसरी 300 sunsari
धनकुटा 300 dhankuta
तेह्रथुम 200 tehrathum
संखुवासभा 200 sankhuwasabha
भोजपुर 250 bhojpur
सोलुखुम्बु 250 solukhumbu
ओखलढुङ्गा 200 okhaldhunga
खोटाङ 200 khotang
उदयपुर 250 udayapur udaypur
सप्तरी 250 saptari
सिराहा 250 siraha
धनुषा 250 dhanusha
महोत्तरी 250 mahottari
सर्लाही 250 sarlahi
रौतहट 250 rautahat
बारा 250 bara
पर्सा 250 parsa
सिन्धुली 250 sindhuli
रामेछाप 200 ramechhap
दोलखा 250 dolakha dolkha
सिन्धुपाल्चोक 250 sindhupalchok
काभ्रेपलाञ्चोक 250 kavrepalanchok kabhrepalanchok kavre
ललितपुर 350 lalitpur
भक्तपुर 350 bhaktapur
काठमाडौं 800 kathmandu kathmadau kathmandau kathmaadau kathmaandu kathmandoo
नुवाकोट 250 nuwakot
रसुवा 200 rasuwa
धादिङ 250 dhading
मकवानपुर 250 makwanpur
चितवन 350 chitwan chitawan
गोरखा 300 gorkha gorakha
लमजुङ 250 lamjung
तनहुँ 250 tanahun tanahu
स्याङ्जा 250 syangja
कास्की 300 kaski
मनाङ 250 manang
मुस्ताङ 250 mustang
म्याग्दी 200 myagdi
पर्वत 250 parbat
बागलुङ 250 baglung
नवलपरासी 250 nawalparasi
नवलपुर 200 nawalpur
परासी 200 parasi
रूपन्देही 250 rupandehi
कपिलवस्तु 250 kapilvastu kapilbastu
पाल्पा 250 palpa
अर्घाखाँची 200 arghakhanchi
गुल्मी 200 gulmi
प्युठान 200 pyuthan
रोल्पा 200 rolpa
रुकुम 200 rukum
दाङ 300 dang
बाँके 250 banke
बर्दिया 250 bardiya
सल्यान 200 salyan
सुर्खेत 250 surkhet
दैलेख 200 dailekh
जाजरकोट 200 jajarkot
डोल्पा 200 dolpa
जुम्ला 250 jumla
कालिकोट 200 kalikot
मुगु 200 mugu
हुम्ला 200 humla
बाजुरा 200 bajura
बझाङ 200 bajhang
अछाम 200 achham
डोटी 200 doti
कैलाली 250 kailali
कञ्चनपुर 250 kanchanpur
डडेल्धुरा 200 dadeldhura
बैतडी 200 baitadi
दार्चुला 200 darchula
# Cities and towns
पोखरा 500 pokhara
विराटनगर 400 biratnagar
वीरगन्ज 350 birgunj birganj
धरान 350 dharan
बुटवल 350 butwal
भरतपुर 300 bharatpur
हेटौंडा 300 hetauda hetaunda
जनकपुर 350 janakpur
जनकपुरधाम 250 janakpurdham
नेपालगन्ज 300 nepalgunj nepalganj
धनगढी 300 dhangadhi
इटहरी 300 itahari
बिर्तामोड 250 birtamod
दमक 250 damak
महेन्द्रनगर 250 mahendranagar
तुलसीपुर 250 tulsipur
घोराही 250 ghorahi
बनेपा 250 banepa
धुलिखेल 250 dhulikhel
कीर्तिपुर 250 kirtipur
सिद्धार्थनगर 250 siddharthanagar
भैरहवा 250 bhairahawa
गौर 200 gaur
राजविराज 250 rajbiraj
लहान 200 lahan
कलैया 200 kalaiya
तानसेन 250 tansen
बेंसीसहर 200 besisahar
नारायणगढ 250 narayangadh narayanghat
थमेल 250 thamel
पाटन 300 patan
बौद्ध 250 boudha baudha
स्वयम्भू 300 swayambhu
पशुपतिनाथ 350 pashupatinath
मुक्तिनाथ 250 muktinath
नगरकोट 250 nagarkot
चन्द्रागिरि 250 chandragiri
गोदावरी 250 godawari
सौराहा 200 sauraha
# Mountains, rivers, lakes, passes
सगरमाथा 450 sagarmatha
हिमालय 450 himalaya himalay
अन्नपूर्ण 350 annapurna
धौलागिरि 300 dhaulagiri
मनास्लु 250 manaslu
कञ्चनजङ्घा 300 kanchanjangha
मकालु 250 makalu
ल्होत्से 200 lhotse
माछापुच्छ्रे 250 machhapuchhre
नारायणी 250 narayani
त्रिशूली 250 trishuli
सेती 250 seti
महाकाली 250 mahakali
फेवा 300 phewa fewa
रारा 250 rara
फोक्सुण्डो 200 phoksundo
भन्ज्याङ 250 bhanjyang
"#;

pub(crate) const WORLD_AND_LOANWORDS: &str = r#"
भारत 400 bharat
चीन 350 chin
अमेरिका 350 amerika
जापान 300 japan
कोरिया 250 koriya
कतार 250 katar
मलेसिया 250 malesiya
दुबई 250 dubai
अस्ट्रेलिया 250 astreliya
बेलायत 250 belayat
एसिया 250 esiya
युरोप 200 yurop
दिल्ली 250 dilli
"#;

pub(crate) const NEPALI_ENTRY_CHUNKS: &[&str] = &[
    FUNCTION_WORDS,
    CONVERSATION_AND_PEOPLE,
    TIME_QUESTIONS_NUMBERS,
    BODY_FOOD_HOME,
    NATURE_PLACES_OBJECTS,
    ADJECTIVES_FEELINGS,
    CORE_VERBS,
    COMMON_VERBS,
    MORE_VERBS,
    ADMINISTRATION,
    EDUCATION_SOCIETY_TECH,
    LITERARY_CULTURE_CALENDAR,
    NEPAL_GEOGRAPHY,
    WORLD_AND_LOANWORDS,
];

pub(crate) const NEPALI_BIGRAMS: &str = r#"
मेरो नाम 100
मेरो देश 85
मेरो घर 85
मेरो साथी 70
मेरो परिवार 60
मेरो काम 65
मेरी आमा 70
मेरो बुवा 60
तपाईंको नाम 100
तपाईंको घर 70
तपाईंलाई कस्तो 70
तपाईंलाई धन्यवाद 80
तपाईं कस्तो 70
तपाईं कहाँ 60
तपाईं घर 65
तपाईं के 75
तपाईं पनि 75
तपाईं सञ्चै 75
तिम्रो नाम 90
तिम्रो घर 60
तिमी कहाँ 75
तिमी कस्तो 75
तिमी के 75
तिमी घर 65
तिमी पनि 75
तिमी सञ्चै 75
हाम्रो देश 90
हाम्रो घर 60
हाम्रो परिवार 50
हाम्रो संस्कृति 40
हामी घर 65
हामी सबै 80
हामी नेपाली 75
हामी पनि 75
उनी पनि 70
नाम के 70
के छ 100
के हो 80
के भयो 80
के गर्दै 70
के गर्ने 60
के खबर 75
के गर्नुहुन्छ 70
के गर्छौ 65
के भन्नुभयो 65
कस्तो छ 100
कस्तो हुनुहुन्छ 60
कस्तो लाग्यो 75
कस्तो भयो 70
सञ्चै छ 90
सञ्चै हुनुहुन्छ 85
सञ्चै छु 80
सन्चै छ 90
सन्चै हुनुहुन्छ 80
ठीक छ 100
ठिक छ 80
ठिकै छ 90
सबै ठीक 80
सबै ठिक 80
राम्रो छ 90
राम्रो भयो 60
राम्रो लाग्यो 75
राम्रो लाग्छ 80
राम्रो काम 75
नराम्रो लाग्यो 65
रमाइलो छ 75
रमाइलो भयो 75
म घर 70
म जान्छु 80
म खान्छु 60
म गर्छु 70
म आउँछु 60
म पनि 60
म त 50
म नेपाली 40
म सञ्चै 65
म ठीक 65
घर जान्छु 100
घर गएँ 60
घर आउनुहोस् 50
घर जानुहुन्छ 70
घर जान्छौ 65
घर जाँदै 70
घर पुगेँ 70
भात खान्छु 90
भात खाएँ 70
भात खानुभयो 60
खाना खान्छु 80
खाना खानुभयो 90
खाना खाएँ 80
खाना खायो 60
खाना खाऔं 65
चिया खान्छु 75
चिया खान 85
चिया खानुभयो 75
चिया पिउँछु 70
पिउने पानी 95
चिसो पानी 85
तातो पानी 85
खाने पानी 80
सफा पानी 75
पानी पिउँछु 70
पानी पर्~यो 70
पानी पर्छ 60
स्कुल जान्छु 70
कलेज जान्छु 60
अफिस जान्छु 60
बजार जान्छु 60
काठमाडौं जान्छु 50
नमस्ते हजुर 60
शुभ प्रभात 95
शुभ रात्रि 95
शुभकामना छ 90
स्वागत छ 90
बधाई छ 90
हार्दिक बधाई 80
क्षमा गर्नुहोस् 90
कृपया भन्नुहोस् 75
कृपया पठाउनुहोस् 70
धेरै धन्यवाद 100
धेरै राम्रो 80
धेरै कम 85
धेरै खुसी 75
धेरै समय 70
धेरै मान्छे 70
धेरै गाह्रो 70
धेरै सजिलो 65
धेरै टाढा 65
धेरै माया 60
अलि कम 80
सबैभन्दा कम 80
निकै कम 75
थोरै कम 65
नयाँ काम 70
फेरि भेटौंला 80
भोलि भेटौंला 60
नेपाल सरकार 80
नेपाल राष्ट्र 65
नेपाली भाषा 70
नेपाली साहित्य 60
नेपाली जनता 50
नेपाली खाना 70
नेपाली गीत 65
काम गर्छु 80
काम गर्दै 60
काम गर्नुपर्छ 60
काम गर्न 70
काम सकियो 75
काम सुरु 70
काम छ 50
काम छैन 65
काम भयो 50
कुरा गर्नुहोस् 50
कुरा भयो 50
कुरा ठीक 60
कुरा राम्रो 60
कुरा बुझेँ 65
एकदम राम्रो 90
एकदम ठीक 85
एकदम गर्मी 80
एकदम चिसो 75
एकदम रमाइलो 80
घुम्न जाने 85
घुम्न जान्छु 80
घुम्न जाऔं 75
पुगेपछि फोन 80
पुगेपछि खबर 75
पुगेपछि म्यासेज 70
हप्ता भेटौंला 75
हप्ता जान्छु 70
हप्ता सुरु 65
एक जना 85
दुई जना 85
तीन जना 85
चार जना 80
पाँच जना 80
कति जना 85
धेरै जना 80
सबै जना 80
माफ गर्नुहोस् 100
थाहा छ 80
थाहा छैन 90
थाहा भयो 75
थाहा पाएँ 65
मलाई थाहा 80
मलाई लाग्छ 70
मलाई मन 60
मलाई भोक 50
मलाई पनि 75
मलाई चाहिन्छ 75
मलाई भन्नुहोस् 65
मलाई दिनुहोस् 65
मन पर्छ 90
मन पर्~यो 85
मन पर्दैन 80
भोक लाग्यो 90
तिर्खा लाग्यो 85
निद्रा लाग्यो 80
खुसी लाग्यो 85
कहाँ जाने 60
कहाँ हो 50
कहाँ हुनुहुन्छ 50
कति हो 60
कति बज्यो 60
कति समय 75
कति पैसा 70
अलि ढिला 60
ढिला हुन्छ 60
ढिला भयो 60
हार्दिक शुभकामना 70
जन्मदिनको शुभकामना 70
नयाँ वर्ष 60
नयाँ साल 70
सहयोग गर्नुहोस् 50
जानकारी दिनुहोस् 50
ध्यान दिनुहोस् 50
प्रतीक्षा गर्नुहोस् 70
गर्न सक्छु 60
गर्न सक्छ 50
गर्न मिल्छ 75
गर्न गाह्रो 65
गर्न सजिलो 65
जान सक्छु 40
जान मिल्छ 70
आउन सक्छु 70
पढ्न जान्छु 70
लेख्न सक्छु 65
बोल्न सक्छु 70
बुझ्न गाह्रो 65
समय छ 70
समय छैन 75
समय भयो 70
एक पटक 85
दुई पटक 75
एक मिनेट 80
एक घण्टा 80
एक दिन 80
हरेक दिन 85
अर्को दिन 75
अर्को हप्ता 75
अर्को महिना 75
प्रदेश सरकार 50
स्थानीय तह 40
शिक्षा मन्त्रालय 40
विकास निर्माण 40
आज म 40
आज के 40
आज पनि 70
आज धेरै 70
आज राम्रो 70
आज बिदा 70
आज बिहान 75
आज राति 75
भोलि बिहान 80
हिजो राति 80
अहिले पनि 65
यो के 50
यो हो 50
यो पनि 70
त्यो हो 40
त्यो पनि 70
हजुर सञ्चै 60
हजुर सन्चै 50
धन्यवाद हजुर 40
धन्यवाद छ 75
"#;

pub(crate) const NEPALI_TRIGRAMS: &str = r#"
# Greetings, wellbeing and courtesy
तपाईंलाई कस्तो छ 95
तपाईं कस्तो हुनुहुन्छ 95
तपाईं सञ्चै हुनुहुन्छ 95
तपाईं सन्चै हुनुहुन्छ 90
हजुर सञ्चै हुनुहुन्छ 90
हजुर सन्चै हुनुहुन्छ 85
हजुर कस्तो हुनुहुन्छ 90
तिमी कस्तो छौ 90
तिमीलाई कस्तो छ 90
तिमी सञ्चै छौ 90
तिमी सन्चै छौ 85
तपाईंको नाम के 95
तिम्रो नाम के 95
मेरो नाम के 60
नाम के हो 95
सबै ठीक छ 90
सबै ठिक छ 90
सबै ठिकै छ 85
म ठीक छु 90
म ठिक छु 90
म सञ्चै छु 95
म सन्चै छु 90
तपाईंलाई धेरै धन्यवाद 95
हजुरलाई धेरै धन्यवाद 90
धेरै धेरै धन्यवाद 95
जन्मदिनको हार्दिक शुभकामना 95
नयाँ वर्षको शुभकामना 90
हार्दिक शुभकामना छ 90
कृपया माफ गर्नुहोस् 95
मलाई माफ गर्नुहोस् 95
कृपया क्षमा गर्नुहोस् 90
कृपया सहयोग गर्नुहोस् 90
कृपया जानकारी दिनुहोस् 90
कृपया ध्यान दिनुहोस् 90
कृपया प्रतीक्षा गर्नुहोस् 85
भोलि फेरि भेटौंला 90
फेरि चाँडै भेटौंला 85
शुभ प्रभात हजुर 80
शुभ रात्रि हजुर 80

# Subject-verb agreement and daily movement
म घर जान्छु 95
म घर गएँ 80
म घर जाँदै 75
तिमी घर जान्छौ 90
तपाईं घर जानुहुन्छ 95
तपाईं घर जानुभयो 85
उनी घर जान्छन् 85
हामी घर जान्छौं 90
म अफिस जान्छु 90
म स्कुल जान्छु 90
म कलेज जान्छु 90
म बजार जान्छु 90
म काठमाडौं जान्छु 85
म पोखरा जान्छु 80
म भोलि आउँछु 90
म अहिले आउँछु 85
म चाँडै आउँछु 85
म पछि आउँछु 80
तपाईं कहिले आउनुहुन्छ 90
तिमी कहिले आउँछौ 85
तपाईं कहाँ हुनुहुन्छ 95
तिमी कहाँ छौ 90
तपाईं कहाँ जानुहुन्छ 90
तिमी कहाँ जान्छौ 90
घर जान सक्छु 85
घर जान चाहन्छु 85
भोलि बिहान भेटौंला 85

# Everyday activities and work
म काम गर्छु 90
म काम गर्दै 85
तिमी काम गर्छौ 85
तपाईं काम गर्नुहुन्छ 90
म भात खान्छु 90
म खाना खान्छु 90
म चिया खान्छु 85
म पानी पिउँछु 90
तपाईंले खाना खानुभयो 95
खाना खानुभयो कि 80
म नेपाली बोल्छु 85
म किताब पढ्छु 85
तपाईं के गर्दै 90
तिमी के गर्दै 90
के गर्दै हुनुहुन्छ 95
के गर्दै छौ 90
के गर्दै छ 85
के गर्दै छु 75
के काम छ 85
के काम गर्दै 80
के कुरा भयो 85
के खबर छ 90
के समस्या छ 85
के भएको हो 85
के गर्न मिल्छ 85
के गर्न पर्छ 80
मैले काम गरेँ 85
मैले खाना खाएँ 90
मैले भात खाएँ 90
मैले कुरा बुझेँ 85
काम गर्न सक्छु 90
काम गर्न पर्छ 85
सहयोग गर्न सक्छु 85
कुरा गर्न चाहन्छु 85

# Knowledge, feelings, modality and disambiguation
मलाई थाहा छैन 98
मलाई थाहा छ 90
मलाई थाहा भयो 80
मलाई मन पर्छ 95
मलाई मन पर्~यो 90
मलाई मन पर्दैन 85
मलाई भोक लाग्यो 95
मलाई तिर्खा लाग्यो 90
मलाई निद्रा लाग्यो 85
मलाई खुसी लाग्यो 90
मलाई राम्रो लाग्यो 90
मलाई राम्रो लाग्छ 85
मलाई अलि समय 80
मलाई सहयोग चाहिन्छ 85
मलाई पानी चाहिन्छ 85
मलाई पनि थाहा 85
म पनि जान्छु 90
म पनि आउँछु 85
म पनि गर्छु 85
म पनि ठीक 80
म पनि ठिक 80
तिमी पनि आऊ 80
हामी पनि जान्छौं 85
पिउने पानी छ 90
पिउने पानी दिनुहोस् 90
चिसो पानी पिउँछु 85
तातो पानी पिउँछु 85
मेरो काम सकियो 85
मेरो काम छ 85
मेरो काम भयो 80
मेरो घर काठमाडौं 80
मेरो घर पोखरा 75
मेरो देश नेपाल 95
हाम्रो देश नेपाल 95
धेरै कम समय 85
धेरै कम छ 85
अलि कम छ 80

# Time, weather, quantities and evaluation
आज अलि ढिला 90
अलि ढिला हुन्छ 95
अलि ढिला भयो 90
धेरै ढिला भयो 90
आज बिदा छ 85
आज काम छ 85
आज काम छैन 80
आज मौसम राम्रो 85
आज पानी पर्छ 85
आज पानी पर्~यो 85
अहिले समय छैन 90
अहिले के छ 80
अहिले कति बज्यो 90
कति बजे आउनुहुन्छ 85
कति पैसा लाग्छ 85
कति समय लाग्छ 90
नेपाल सरकार र 70
नेपाली भाषा र 80
नेपाली भाषा साहित्य 80
केही समस्या छैन 90
कुनै समस्या छैन 90
केही काम छ 85
केही कुरा भन्नुहोस् 80
धेरै राम्रो छ 95
धेरै राम्रो भयो 90
धेरै राम्रो लाग्यो 90
एकदम राम्रो छ 95
एकदम ठीक छ 90
एकदम ठिक छ 90
यो धेरै राम्रो 90
यो काम राम्रो 85
यो किताब राम्रो 80
यो मेरो घर 85
त्यो मेरो साथी 80
"#;

pub(crate) const ENGLISH_STARTER_TIERS: &[(u16, &str)] = &[
    (
        950,
        r#"
            the be to of and a in that have i it for not on with he as you do at this but his by from
            they we say her she or an will my one all would there their what so up out if about who get
            which go me when make can like time no just him know take people into year your good some
            could them see other than then now look only come its over think also back after use two how
            our work first well way even new want because any these give day most us is are was were been
            has had did does am
        "#,
    ),
    (
        700,
        r#"
            said got made went came told asked called tried used thought very really much many more here
            where why yes ok okay hello hi hey thanks thank please sorry sure fine great nice love happy
            today tomorrow yesterday tonight morning night week weekend month home house school office
            meeting email phone call message send sent reply later soon again still already always never
            something nothing anything everything someone everyone place life friend friends family name
            water food help need feel let put keep tell ask seem leave try mean find show same each those
            should may might must right left long little old great big small next last better best every
            done going doing being having coming
        "#,
    ),
    (
        450,
        r#"
            hope wish wait stay arrive return bring buy sell pay cost price money bank card shop market
            store car bus train plane road street travel trip hotel room door window table chair bed
            computer laptop internet website app video photo music song movie book news paper letter
            question answer problem idea plan project team boss job company business class teacher student
            exam test result party birthday holiday festival weather rain sun hot cold warm early late fast
            slow easy hard bad worse worst beautiful pretty sad angry tired busy free ready important
            possible different second third red blue green black white color number three four five six
            seven eight nine ten hundred thousand man woman child children boy girl mother father brother
            sister son daughter wife husband tea coffee milk rice bread lunch dinner breakfast eat drink
            sleep walk run read write speak talk listen learn teach study play watch open close start stop
            finish begin understand remember forget believe welcome congratulations evening afternoon
            minute hour city country world government office online offline password account update
            download upload share check order delivery support service information address number
        "#,
    ),
    (
        250,
        r#"
            Monday Tuesday Wednesday Thursday Friday Saturday Sunday January February March April May June
            July August September October November December Nepal Kathmandu Pokhara India English Nepali
            Google Facebook YouTube WhatsApp Viber Instagram receive believe definitely separate necessary
            tomorrow's weird friendship relationship beginning library government environment schedule
            calendar appointment document documents invoice payment budget report review deadline
            available interesting experience opportunity university college hospital doctor medicine
            health exercise mountain river village temple trekking tourism culture tradition language
            keyboard mobile charger battery screen camera selfie message messages notification settings
            profile status story comment like likes follow follower followers subscribe channel
            congrats anyway actually basically seriously probably maybe exactly absolutely certainly
            completely especially finally immediately recently usually quickly
        "#,
    ),
];

pub(crate) const ENGLISH_STARTER_BIGRAMS: &str = r#"
        thank you 100
        thanks for 60
        good morning 95
        good night 85
        good luck 70
        good evening 60
        happy birthday 100
        happy new 60
        new year 70
        how are 85
        are you 90
        see you 85
        you soon 50
        i am 90
        i will 70
        i have 70
        i think 60
        of the 90
        in the 90
        on the 70
        to the 70
        at the 60
        for the 60
        let me 70
        let us 50
        talk to 60
        on my 50
        my way 50
        no problem 60
        of course 60
        take care 80
        have a 70
        a good 50
        a nice 50
        best wishes 60
        very much 70
        can you 70
        do you 70
        will be 70
        it is 70
        this is 70
        send me 60
        call me 60
        please send 50
        what is 60
        how is 50
        miss you 60
        love you 70
    "#;

/// Common English words used in Nepali-English code-switching (`EnglishCodeSwitchWords.kt`).
pub const ENGLISH_CODE_SWITCH_WORDS: &[&str] = &[
    "account",
    "actually",
    "adapter",
    "admin",
    "agenda",
    "ai",
    "airport",
    "am",
    "ambulance",
    "android",
    "anyway",
    "app",
    "appointment",
    "approved",
    "apps",
    "assignment",
    "atm",
    "attachment",
    "awesome",
    "backup",
    "bank",
    "basically",
    "battery",
    "best",
    "bill",
    "birthday",
    "bluetooth",
    "boarding",
    "booking",
    "boss",
    "branch",
    "bro",
    "browser",
    "budget",
    "bug",
    "burger",
    "bus",
    "busy",
    "bye",
    "cake",
    "calendar",
    "call",
    "camera",
    "campus",
    "cancelled",
    "canteen",
    "card",
    "cash",
    "charge",
    "charger",
    "chat",
    "check",
    "class",
    "client",
    "clinic",
    "cloud",
    "code",
    "coffee",
    "college",
    "comment",
    "commit",
    "company",
    "computer",
    "confirmed",
    "congrats",
    "congratulations",
    "cool",
    "data",
    "database",
    "date",
    "deadline",
    "dear",
    "delivery",
    "diesel",
    "discount",
    "doctor",
    "document",
    "documents",
    "done",
    "down",
    "download",
    "drive",
    "email",
    "emergency",
    "exam",
    "facebook",
    "fast",
    "feedback",
    "file",
    "files",
    "fine",
    "flight",
    "folder",
    "forwarded",
    "free",
    "friend",
    "friends",
    "gb",
    "github",
    "gmail",
    "good",
    "goodbye",
    "google",
    "great",
    "group",
    "happy",
    "hardware",
    "hello",
    "helmet",
    "hey",
    "hi",
    "high",
    "holiday",
    "hospital",
    "hostel",
    "hotel",
    "hotspot",
    "id",
    "idea",
    "instagram",
    "install",
    "internet",
    "internship",
    "invoice",
    "job",
    "juice",
    "keyboard",
    "km",
    "laptop",
    "late",
    "leave",
    "lecture",
    "license",
    "like",
    "likes",
    "link",
    "location",
    "login",
    "logout",
    "low",
    "luggage",
    "madam",
    "mail",
    "manager",
    "market",
    "maybe",
    "mb",
    "meeting",
    "menu",
    "merge",
    "message",
    "messages",
    "messenger",
    "mobile",
    "model",
    "morning",
    "mouse",
    "movie",
    "music",
    "network",
    "news",
    "nice",
    "night",
    "no",
    "number",
    "offer",
    "office",
    "offline",
    "ok",
    "okay",
    "online",
    "order",
    "otp",
    "parking",
    "party",
    "passport",
    "password",
    "payment",
    "pdf",
    "pending",
    "petrol",
    "pharmacy",
    "phone",
    "photo",
    "photos",
    "pin",
    "pizza",
    "plan",
    "please",
    "pm",
    "post",
    "prescription",
    "presentation",
    "price",
    "printer",
    "problem",
    "profile",
    "project",
    "pull",
    "push",
    "radio",
    "ready",
    "really",
    "receipt",
    "reel",
    "refund",
    "rent",
    "report",
    "reschedule",
    "reset",
    "restaurant",
    "result",
    "review",
    "router",
    "sad",
    "salary",
    "sale",
    "schedule",
    "scholarship",
    "school",
    "screen",
    "screenshot",
    "selfie",
    "semester",
    "send",
    "seriously",
    "server",
    "service",
    "setting",
    "settings",
    "share",
    "shift",
    "shop",
    "signal",
    "sir",
    "slow",
    "sms",
    "software",
    "song",
    "sorry",
    "spreadsheet",
    "status",
    "story",
    "submit",
    "super",
    "support",
    "sure",
    "syllabus",
    "system",
    "task",
    "taxi",
    "team",
    "test",
    "thank",
    "thanks",
    "thankyou",
    "ticket",
    "tiktok",
    "time",
    "traffic",
    "transfer",
    "tuition",
    "tv",
    "twitter",
    "ui",
    "university",
    "update",
    "updates",
    "upgrade",
    "upload",
    "user",
    "username",
    "verify",
    "version",
    "viber",
    "video",
    "videos",
    "visa",
    "wait",
    "wallet",
    "warranty",
    "web",
    "website",
    "weekend",
    "welcome",
    "whatsapp",
    "wifi",
    "work",
    "yes",
    "youtube",
    "zoom",
];
