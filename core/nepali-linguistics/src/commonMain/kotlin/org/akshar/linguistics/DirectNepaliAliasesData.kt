/*
 * Copyright (C) 2026 The Akshar Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * ---
 * Curated non-English-colliding Nepali direct transliteration aliases adapted from
 * NikitHamal/transliteration (`desktop-data-v1/direct_ne.tsv`, upstream repo commit
 * `a555f6d3eb253aa35449f85121d07bf9aeda4722`, MIT License, Copyright (c) 2026 Nikit Hamal).
 * Filtered to exclude English code-switching loanwords so Akshar preserves intentional English.
 */

package org.akshar.linguistics

internal object DirectNepaliAliasesData {
    private val RAW_TSV: String = """
aaeko	आएको
aaena	आएन
aaera	आएर
aafai	आफै
aafnai	आफ्नै
aafno	आफ्नो
aako	आएको	आको
aama	आमा
aath	आठ
aauchha	आउँछ
aauchhu	आउँछु
aaunchhu	आउँछु
aauxa	आउँछ
aauxu	आउँछु
aayena	आएन
aayera	आएर
aayesi	आएपछि
aayo	आयो
abhyaas	अभ्यास
abhyas	अभ्यास
adhyayan	अध्ययन
ae	ए
afai	आफै
afu	आफू
agadi	अगाडि
ahile	अहिले
aj	आज
aja	आज
alik	अलिक
alikati	अलिकति
ama	आमा
angreji	अङ्ग्रेजी	अंग्रेजी
ani	अनि
ank	अङ्क	अंक
anka	अङ्क
artha	अर्थ
aru	अरू
arulai	अरूलाई
aunchhu	आउँछु
aunuhos	आउनुहोस्
aunus	आउनुस्
auxa	आउँछ
bacha	बच्चा
bachcha	बच्चा
bahini	बहिनी
bajai	बज्यै
bajar	बजार
baje	बाजे
bakya	वाक्य
baras	वर्ष
barsha	वर्ष
bascha	बस्छ
basesi	बसेपछि
basnus	बस्नुस्
basyo	बस्यो
bata	बाट
bazar	बजार
beluka	बेलुका
belukaa	बेलुका
bhaeko	भएको
bhaena	भएन
bhaera	भएर
bhai	भाइ	भाई
bhaisakyo	भइसक्यो
bhaktapur	भक्तपुर
bhanchhu	भन्छु
bhanda	भन्दा
bhandai	भन्दै
bhane	भने
bhanera	भनेर
bhannus	भन्नुस्
bhanxu	भन्छु
bhanyo	भन्यो
bhasa	भाषा
bhasha	भाषा
bhat	भात
bhauju	भाउजु
bhaye	भए
bhayeko	भएको
bhayena	भएन
bhayera	भएर
bhayo	भयो
bholi	भोलि
bidyalaya	विद्यालय
bidyarthi	विद्यार्थी
bigyan	विज्ञान
biha	बिहे
bihana	बिहान
bihe	बिहे
birsinu	बिर्सनु
bua	बुवा
buba	बुबा
bujhchhu	बुझ्छु
bujhe	बुझे
bujhinchha	बुझिन्छ
bujhyo	बुझ्यो
buwa	बुवा
byakaran	व्याकरण
cha	छ
chahanchhu	चाहन्छु
chahi	चाहिँ
chahin	चाहिँ
chahina	चाहिँदैन
chahinchha	चाहिन्छ
chahiyo	चाहियो
chai	चाहिँ	चाई
chaina	छैन
char	चार
chara	चरा
chha	छ
chhaina	छैन
chhan	छन्
chhatra	छात्र
chhatrachhatra	छात्रछात्रा
chhau	छौ
chhaun	छौँ
chheu	छेउ
chhin	छिन्	छिन
chhitai	छिट्टै	छिटै
chhittai	छिट्टै
chhu	छु
chiya	चिया
chiyaa	चिया
chowmein	चाउमिन
dai	दाइ	दाजु
daju	दाजु
dal	दाल
dar	डर	दर
das	दश	दस
dasisakeko	डसिसकेको
dasnu	डस्नु
dasyo	डस्यो
dauda	दौड
daudanu	दौडनु
dekhchhu	देख्छु
dekhi	देखि
dekhxu	देख्छु
dekhyo	देख्यो
desh	देश
deu	देऊ
dhanna	धन्न
dhannai	झन्डै
dhanyabad	धन्यवाद
dhanyawad	धन्यवाद
dherai	धेरै
didi	दिदी
din	दिन
dinuhos	दिनुहोस्
dinus	दिनुस्
dudh	दूध
ek	एक
ekchoti	एकचोटि
fachcha	फच्चा
feri	फेरि
gaeko	गएको
gaena	गएन
gaera	गएर
gaiz	गाइज
gana	गाना	गान
ganit	गणित
gara	गर
garchha	गर्छ
garchhau	गर्छौ
garchhu	गर्छु
gardai	गर्दै
gardina	गर्दिन
gareko	गरेको
garera	गरेर
garesi	गरेपछि
garnu	गर्नु
garnuhos	गर्नुहोस्
garnus	गर्नुस्
garxa	गर्छ
garxu	गर्छु
garyau	गर्यौ
garyo	गर्यो
gau	गाउँ
gaun	गाउँ
gaunpalika	गाउँपालिका
gayena	गएन
gayera	गएर
gayesi	गएपछि
gayo	गयो
gda	गर्दा
ghar	घर
gharbata	घरबाट
gharkam	घरकाम
gharma	घरमा
grda	गर्दा
grihakarya	गृहकार्य
grne	गर्ने
grnu	गर्नु
grxa	गर्छ
grxu	गर्छु
guyz	गाइज
haha	हाहा
hai	है
hajar	हजार
hajur	हजुर
hami	हामी
hamilai	हामीलाई
hamile	हामीले
hamle	हामीले
hamro	हाम्रो
hanchha	हान्छ
hande	हान्देँ
hano	हान्यो
hanxa	हान्छ
hanyo	हान्यो
hapta	हप्ता
haru	हरू	हरु
haryo	हरायो	हार्यो
hasdai	हाँस्दै
hasera	हाँसेर
hasna	हाँस्न
hasne	हाँस्ने
hasyau	हाँस्यौँ
hasyo	हाँस्यो
hehe	हेहे
herchhu	हेर्छु
hernus	हेर्नुस्
herxu	हेर्छु
hijo	हिजो
hoina	होइन
hola	होला
hudaina	हुँदैन
huncha	हुन्छ
hunchha	हुन्छ
hunna	हुन्न
hunu	हुनु
hunxa	हुन्छ
jaanchhu	जान्छु
jaane	जाने
jaanxu	जान्छु
jaaun	जाऊँ
janchhu	जान्छु
jau	जाऊँ
jhandai	झन्डै
jilla	जिल्ला
k	के
ka	का
kaam	काम
kabita	कविता
kaha	कहाँ
kahan	कहाँ
kahile	कहिले
kaile	कहिले
kaksha	कक्षा
kakshama	कक्षामा
kakshya	कक्षा
kalam	कलम
kam	काम
kapi	कापी
kasari	कसरी
kasko	कसको
kasle	कसले
kasto	कस्तो
katha	कथा
kathmandu	काठमाडौँ	काठमाडौँ
kati	कति
kavita	कविता
ke	के
kehi	केही
kei	केही
keta	केटा
keti	केटी
khaanu	खानु
khaaunchhu	खाउँछु
khaera	खाएर
khai	खै
khana	खाना
khanchhu	खान्छु
khanxu	खान्छु
khatra	खतरा
khayena	खाएन
khayera	खाएर
khayesi	खाएपछि
khayo	खायो
khel	खेल
khelchhu	खेल्छु
khelnu	खेल्नु
khtra	खतरा
khushi	खुसी
khusi	खुसी
khusii	खुसी
ki	की	कि
kina	किन
kinabhane	किनभने
kinye	किने
kitab	किताब
kitabharu	किताबहरू
kolej	कलेज
kripaya	कृपया
kripya	कृपया
kun	कुन
kunai	कुनै
laagchha	लाग्छ
lagchha	लाग्छ
lagxa	लाग्छ
lagyo	लाग्यो
lai	लाई
lakh	लाख
lalitpur	ललितपुर
lekh	लेख
lekhchhu	लेख्छु
lekhnu	लेख्नु
linuhos	लिनुहोस्
lol	लोल
lyayera	ल्याएर
maaf	माफ
maaph	माफ
mahavidyalaya	महाविद्यालय
mahila	महिला
mahina	महिना
majja	मज्जा	मजा
malai	मलाई
manche	मान्छे
manchhe	मान्छे
manis	मानिस
mazaa	मजा
mazza	मज्जा
mera	मेरा
meri	मेरी
mero	मेरो
mitho	मीठो
mitra	मित्र
momo	मोमो
motai	मोटाइ
nabirsinu	नबिर्सनु
nagarpalika	नगरपालिका
nai	नै
namaskar	नमस्कार
namaste	नमस्ते
naramro	नराम्रो
natak	नाटक
natija	नतिजा
nau	नौ
nepal	नेपाल
nepali	नेपाली
nepalma	नेपालमा
nibandha	निबन्ध
nijee	निजी
nisko	निस्क्यो
niskyo	निस्क्यो
omg	ओएमजी
paanch	पाँच
paani	पानी
paath	पाठ
paaye	पाए
pachhi	पछि
pachi	पछि
padchan	पढ्छन्
padchau	पढ्छौ
padchha	पढ्छ
padchhau	पढ्छौ
padchhu	पढ्छु
padchu	पढ्छु
padera	पढेर
padhchhu	पढ्छु
padhera	पढेर
padhnu	पढ्नु
padhxu	पढ्छु
padhyo	पढ्यो
padxan	पढ्छन्
padxau	पढ्छौ
padxu	पढ्छु
paera	पाएर
pahile	पहिले
paisa	पैसा
paiyo	पाइयो
panch	पाँच
pani	पनि	पानी
parcha	पर्छ
parchha	पर्छ
pariksha	परीक्षा
parikshama	परीक्षामा
parinam	परिणाम
parnu	पर्नु
parxa	पर्छ
paryo	पर्यो
paseena	पसिना
pasina	पसिना
patyar	पत्यार
pauchhu	पाउँछु
paunu	पाउनु
pauxu	पाउँछु
payena	पाएन
payera	पाएर
pheri	फेरि
plz	प्लिज
pokhara	पोखरा
pradesh	प्रदेश
prashna	प्रश्न
prasna	प्रश्न
prasnapatra	प्रश्नपत्र
purna	पूर्ण
purnank	पूर्णाङ्क
purush	पुरुष
pustak	पुस्तक
raat	रात
raftaar	रफ्तार
raftar	रफ्तार
rahecha	रहेछ
rahechha	रहेछ
rahenchha	रहेछ
raichha	रहेछ
raixa	रहेछ
rajya	राज्य
ramailo	रमाइलो
ramri	राम्री
ramro	राम्रो
rati	राति
reply	रिप्लाई
roti	रोटी
saal	साल
saat	सात
saathi	साथी
sabai	सबै
sabailai	सबैलाई
sabda	शब्द
sadak	सडक
sae	सय
sahar	सहर
sajh	साँझ	साझ
sakchhu	सक्छु
sakdina	सक्दिन
sakiena	सकिएन
sakinchha	सकिन्छ
sakiyena	सकिएन
sakxu	सक्छु
saley	साले
samadhan	समाधान
samajik	सामाजिक
samay	समय
samma	सम्म
sanchai	सञ्चै
sanga	सँग
sangai	सँगै
sare	सरे	सारे
sarkar	सरकार
sarkari	सरकारी
sarpa	सर्प
sarpo	सर्प
sathi	साथी
sathiharu	साथीहरू
sayaa	सय
shabda	शब्द
shiksha	शिक्षा
shikshak	शिक्षक
shikshika	शिक्षिका
shubhaaratri	शुभरात्रि
shubhakamana	शुभकामना
shubhaprabhat	शुभप्रभात
sikchhu	सिक्छु
sikna	सिक्न
siksha	शिक्षा
sikshak	शिक्षक
sikxu	सिक्छु
sinka	सिन्का
sita	सित
skul	स्कुल
skulma	स्कुलमा
suna	सुन
sunchhu	सुन्छु
sunnus	सुन्नुस्
sunxu	सुन्छु
sutchhu	सुत्छु
sutnu	सुत्नु
swagat	स्वागत
swagatam	स्वागतम्
tada	टाढा
tapai	तपाईं
tapaiharu	तपाईंहरू
tapaiko	तपाईंको
tapailai	तपाईंलाई
tapain	तपाईं
tara	तर
tarkari	तरकारी
teha	त्यहाँ
tehi	त्यही
tesai	त्यसै
tesaile	त्यसैले
tesari	त्यसरी
tesko	त्यसको
teslai	त्यसलाई
tesle	त्यसले
teso	त्यसो
tespachi	त्यसपछि
testai	त्यस्तै
testo	त्यस्तो
teta	त्यता
teti	त्यति
tetro	त्यत्रो
theek	ठीक
thiena	थिएन
thik	ठीक
thikai	ठीकै
thiyau	थियौ
thiyo	थियो
thiyon	थिएन
thorai	थोरै
timi	तिमी
timilai	तिमीलाई
timro	तिम्रो
tis	तीस
tw	त
tww	त
tya	त्यहाँ
tyaha	त्यहाँ
tyahan	त्यहाँ
tyasaile	त्यसैले
tyaspachi	त्यसपछि
tyasto	त्यस्तो
tyo	त्यो
u	ऊ
udaharan	उदाहरण
unko	उनको
unlai	उनलाई
unle	उनले
upanyas	उपन्यास
usko	उसको
uslai	उसलाई
usle	उसले
uthnu	उठ्नु
uthyo	उठ्यो
uttar	उत्तर
vaat	भात
vage	भागे
vagera	भागेर
vagyo	भाग्यो
vai	भाइ
vaisakyo	भइसक्यो
vako	भएको
vakya	वाक्य
vanchha	भन्छ
vanchhu	भन्छु
vanda	भन्दा
vandai	भन्दै
vaneko	भनेको
vanera	भनेर
vanna	भन्न
vannu	भन्नु
vanxa	भन्छ
vanxan	भन्छन्
vanxu	भन्छु
vanya	भन्या
vanyau	भन्यौ
vanyo	भन्यो
vaye	भए
vayeko	भएको
vayena	भएन
vayera	भएर
vayesi	भएपछि
vayo	भयो
vetyo	भेट्यो
vidyalaya	विद्यालय
vidyarthi	विद्यार्थी
vigyan	विज्ञान
vitra	भित्र
vlog	भ्लग
vok	भोक
vyakaran	व्याकरण
widyarthi	विद्यार्थी
xa	छ
xaina	छैन
xan	छन्
xatra	छात्र
xau	छौ
xaun	छौँ
xeu	छेउ
xu	छु
yaar	यार
yaarr	यार
yaha	यहाँ
yahan	यहाँ
yar	यार
yarr	यार
yeha	यहाँ
yehi	यही
yesai	यसै
yesaile	यसैले
yesari	यसरी
yesko	यसको
yeslai	यसलाई
yesle	यसले
yeso	यसो
yestai	यस्तै
yesto	यस्तो
yeta	यता
yrr	यार
banda	बन्द	बन्दा
aile	अहिले
joro	ज्वरो
aagan	आँगन
sarak	सडक
""".trimIndent()

    /**
     * Akshar-authored supplement (NOT from upstream `direct_ne.tsv`): usual spellings the lattice
     * reads wrongly (`gatey`), and high-frequency standard Nepali nouns absent from the bundled core lexicon whose naive lattice reading is wrong
     * (e.g. `rajniti` would otherwise yield `रज्ञिति`/`रज्निति`). Entries here are original
     * Akshar data under the Apache License 2.0.
     */
    private val AKSHAR_CURATED_TSV: String = """
rajniti	राजनीति
raajniti	राजनीति
gatey	गते
""".trimIndent()

    val aliases: Map<String, List<String>> by lazy {
        val map = HashMap<String, List<String>>(768)
        for (line in (RAW_TSV + "\n" + AKSHAR_CURATED_TSV).lineSequence()) {
            if (line.isEmpty()) continue
            val parts = line.split('\t')
            if (parts.size >= 2 && parts[0].isNotEmpty()) {
                val cands = parts.subList(1, parts.size).filter { it.isNotEmpty() }
                if (cands.isNotEmpty()) {
                    map[parts[0]] = cands
                }
            }
        }
        map
    }
}
