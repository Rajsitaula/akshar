#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Hand-written Nepali material of the offline generator: verbs, phrases, frames and fillers.

Everything here was written for this tool. No sentence comes from a corpus, a benchmark or a
website. Conjugation follows ``docs/skills/nepali-byakaran/references/kriya-vakya.md``.

``{...}`` directly after a Devanagari word is its Roman form where spelling cannot decide it
(``दिन{dina}``); ``<...>`` is a slot.
"""

from __future__ import annotations

from typing import Dict, List, NamedTuple, Tuple

from romanizer import romanize_word

H = "\u094d"
ZWJ = "\u200d"

# --- Verbs -------------------------------------------------------------------------------------

# Vowel stems: present base, base before -न/-नु, base before -दै, past base, imperative (तिमी).
_VOWEL_STEMS = {
    "खा": ("खान्छ", "खान", "खाँद", "खा", "खाऊ"),
    "जा": ("जान्छ", "जान", "जाँद", "ग", "जाऊ"),
    "दि": ("दिन्छ", "दिन", "दिँद", "दि", "देऊ"),
    "लि": ("लिन्छ", "लिन", "लिँद", "लि", "लेऊ"),
    "धु": ("धुन्छ", "धुन", "धुँद", "धो", "धोऊ"),
}
INTRANSITIVE = frozenset("जा आउ उठ् बस् सुत् पुग् हिँड् चढ् घुम्".split())

# Subject persons: 0 म, 1 हामी, 2 तिमी, 3 तपाईं, 4 ऊ, 5 उहाँ, 6 उनीहरू
_PRESENT = ("ु", "ौँ", "ौ", None, "", None, "न्")


class Verb:
    """All forms the frames need, for one stem such as ``गर्``, ``बनाउ`` or ``जा``."""

    def __init__(self, stem: str) -> None:
        self.stem = stem
        self.transitive = stem not in INTRANSITIVE
        if stem in _VOWEL_STEMS:
            self.kind = "vowel"
            self.present, self.inf_base, self.da_base, self.past_base, self._imperative = _VOWEL_STEMS[stem]
        elif stem.endswith("उ"):
            self.kind = "vowel"
            short = stem[:-1]
            self.present, self.inf_base, self.da_base = stem + "ँछ", stem + "न", stem + "ँद"
            self.past_base, self._imperative = short, short + "ऊ"
        else:
            self.kind = "consonant"
            self.present, self.inf_base, self.da_base = stem + "छ", stem + "न", stem + "द"
            self.past_base = stem[:-1]
            self._imperative = stem[:-1] + "{" + romanize_word(stem) + "a}"

    # non-finite
    def infinitive(self) -> str:
        return self.inf_base + ("{dina}" if self.stem == "दि" else "")

    def nu(self) -> str:
        return self.inf_base + "ु"

    def ne(self) -> str:
        return self.inf_base + "े"

    def _e(self) -> str:
        return self.past_base + ("ए" if self.kind == "vowel" else "े")

    def having(self) -> str:
        return self._e() + "र"

    def after(self) -> str:
        return self._e() + "पछि"

    def while_(self) -> str:
        return self.da_base + "ा"

    # finite
    def finite(self, tense: str, person: int) -> str:
        return getattr(self, "_" + tense)(person)

    def _present(self, p: int) -> str:
        return self.nu() + "हुन्छ" if p in (3, 5) else self.present + _PRESENT[p]

    def _present_negative(self, p: int) -> str:
        if p in (3, 5):
            return self.nu() + "हुन्न"
        return self.da_base + ("िनँ", "ैनौँ", "ैनौ", "", "ैन", "", "ैनन्")[p]

    def _future(self, p: int) -> str:
        return self.nu() + "हुनेछ" if p in (3, 5) else self.ne() + "छ" + _PRESENT[p]

    def _past(self, p: int) -> str:
        if p in (3, 5):
            return self.nu() + "भयो"
        if self.kind == "vowel":
            return self.past_base + ("एँ", "यौँ", "यौ", "", "यो", "", "ए")[p]
        joiner = ZWJ if self.stem.endswith("र्") else ""
        y = H + joiner + "य"
        return self.past_base + ("ेँ", y + "ौँ", y + "ौ", "", y + "ो", "", "े")[p]

    def _past_negative(self, p: int) -> str:
        if p in (3, 5):
            return self.nu() + "भएन"
        if self.kind == "vowel":
            return self.past_base + ("इनँ", "एनौँ", "एनौ", "", "एन", "", "एनन्")[p]
        return self.past_base + ("िनँ", "ेनौँ", "ेनौ", "", "ेन", "", "ेनन्")[p]

    def _perfect(self, p: int) -> str:
        if p in (3, 5):
            return self.nu() + "भएको छ"
        ko = self._e() + ("का" if p in (1, 2, 6) else "को")
        return ko + " छ" + _PRESENT[p]

    def _progressive(self, p: int) -> str:
        return self.da_base + "ै " + ("हुनुहुन्छ" if p in (3, 5) else "छ" + _PRESENT[p])

    def _past_progressive(self, p: int) -> str:
        was = ("थिएँ", "थियौँ", "थियौ", "हुनुहुन्थ्यो", "थियो", "हुनुहुन्थ्यो", "थिए")[p]
        return self.da_base + "ै " + was

    def imperative(self, polite: bool, negative: bool = False) -> str:
        if polite:
            return ("न" if negative else "") + self.nu() + "होस्"
        form = self._imperative
        if negative:
            form = "न" + form.replace("{", "{na")
        return form


_CACHE: Dict[str, Verb] = {}


def verb(stem: str) -> Verb:
    if stem not in _CACHE:
        _CACHE[stem] = Verb(stem)
    return _CACHE[stem]


ERGATIVE_TENSES = frozenset({"past", "past_negative", "perfect"})

TIMES: Dict[str, Tuple[str, ...]] = {
    "past": ("हिजो", "अस्ति", "आज बिहान", "हिजो बेलुका", "गएको हप्ता", "भर्खरै", "हिजो राति", "गएको महिना", "अघि"),
    "past_negative": ("हिजो", "अस्ति", "आज", "गएको हप्ता", "यसपालि", "हिजो दिनभरि", "गएको महिना"),
    "perfect": ("आज", "यसपालि", "भर्खरै", "यो हप्ता", "पहिले नै", "धेरै पटक"),
    "present": ("सधैँ", "दिनहुँ", "कहिलेकाहीँ", "हरेक शनिबार", "प्रायः", "बेलुकीपख", "बिहानबिहान", "फुर्सद हुँदा"),
    "present_negative": ("आजकल", "अचेल", "शनिबार", "कहिल्यै", "अहिले", "जाडोमा"),
    "future": ("भोलि", "पर्सि", "अर्को हप्ता", "अर्को महिना", "भोलि बिहान", "यही शुक्रबार", "केही दिनपछि", "दशैँपछि"),
    "progressive": ("अहिले", "आजकल", "यतिबेला", "अचेल", "अहिलेसम्म"),
    "past_progressive": ("त्यतिबेला", "हिजो बेलुका", "अघि", "हिजो दिउँसो", "त्यो दिन"),
}
TENSES = tuple(TIMES)


class Subject(NamedTuple):
    nominative: str
    ergative: str
    person: int


def _s(text: str, person: int) -> Subject:
    irregular = {"म": "मैले", "ऊ": "उसले", "उनी": "उनले"}
    return Subject(text, irregular.get(text, text + "ले"), person)


PRONOUNS = tuple(_s(t, p) for t, p in (("म", 0), ("हामी", 1), ("तिमी", 2), ("तपाईं", 3), ("ऊ", 4), ("उहाँ", 5), ("उनीहरू", 6), ("उनी", 6)))
KIN = tuple(_s(t, p) for t, p in (
    ("आमा", 5), ("बुबा", 5), ("दाइ", 5), ("दिदी", 5), ("भाइ", 4), ("काका", 5), ("हजुरआमा", 5), ("हजुरबुबा", 5),
    ("मामा", 5), ("भाउजू", 5), ("छोरो", 4), ("साथीहरू", 6), ("केटाकेटीहरू", 6), ("फुपू", 5), ("छिमेकीहरू", 6),
))
SUBJECTS: Dict[str, Tuple[Subject, ...]] = {
    "default": PRONOUNS + KIN,
    "education_exams": PRONOUNS + tuple(_s(t, p) for t, p in (("विद्यार्थीहरू", 6), ("सर", 5), ("मिस", 5), ("कक्षाका साथीहरू", 6), ("छोरो", 4), ("भाइ", 4))),
    "business_office": PRONOUNS + tuple(_s(t, p) for t, p in (("म्यानेजर", 5), ("कर्मचारीहरू", 6), ("हाम्रो टोली", 4), ("लेखापाल", 5), ("सहकर्मीहरू", 6), ("निर्देशक", 5))),
    "technology_programming": PRONOUNS + tuple(_s(t, p) for t, p in (("हाम्रो टोली", 4), ("दाइ", 5), ("साथीहरू", 6), ("भाइ", 4))),
    "agriculture_rural": tuple(_s(t, p) for t, p in (("म", 0), ("हामी", 1), ("किसानहरू", 6), ("बुबा", 5), ("आमा", 5), ("गाउँलेहरू", 6), ("काका", 5), ("छिमेकीहरू", 6), ("दाइ", 5), ("तपाईं", 3))),
    "news_journalism": tuple(_s(t, p) for t, p in (("सरकार", 4), ("प्रहरी", 4), ("मन्त्रालय", 4), ("समिति", 4), ("नगरपालिका", 4), ("आयोग", 4), ("मन्त्री", 5), ("स्थानीयवासी", 6), ("प्रदेश सरकार", 4), ("विपक्षी दलहरू", 6), ("अधिकारीहरू", 6))),
    "government_admin": tuple(_s(t, p) for t, p in (("वडा कार्यालय", 4), ("नगरपालिका", 4), ("म", 0), ("तपाईं", 3), ("सेवाग्राहीहरू", 6), ("वडाध्यक्ष", 5), ("कर्मचारीहरू", 6), ("हामी", 1), ("गाउँपालिका", 4))),
    "nepali_literature": tuple(_s(t, p) for t, p in (("म", 0), ("कवि", 5), ("उनी", 6), ("हामी", 1), ("लेखक", 5), ("ऊ", 4), ("कथाकार", 5), ("उनीहरू", 6))),
    "formal_informal": tuple(_s(t, p) for t, p in (("हामी", 1), ("तपाईं", 3), ("उहाँ", 5), ("म", 0), ("अध्यक्ष", 5), ("आयोजकहरू", 6), ("प्रमुख अतिथि", 5))),
    "questions_commands": tuple(_s(t, p) for t, p in (("तिमी", 2), ("तपाईं", 3), ("उहाँ", 5), ("ऊ", 4), ("भाइ", 4), ("दिदी", 5), ("उनीहरू", 6))),
}

# --- Verb phrases: "object|stem" ---------------------------------------------------------------


def _vp(text: str) -> Tuple[Tuple[str, str], ...]:
    out = []
    for item in text.split(";"):
        if item.strip():
            obj, stem = item.strip().rsplit("|", 1)
            out.append((obj.strip(), stem.strip()))
    return tuple(out)


VERB_PHRASES: Dict[str, Tuple[Tuple[str, str], ...]] = {
    "everyday_conversation": _vp(
        "तरकारी|काट्; कोठा सफा|गर्; मैलो लुगा|धु; चिया|पकाउ; भात|खा; भाँडा|माझ्; सबेरै|उठ्; छिमेकीलाई|भेट्;"
        "पुरानो किताब|पढ्; रेडियो|सुन्; झ्याल|खोल्; धारामा पानी|भर्; छतमा|बस्; आँगन|बढार्; दूध|तताउ; हराएको चाबी|खोज्;"
        "फूलमा पानी|हाल्; बाटोमा साथीलाई|भेट्; पर्दा|फेर्; ढिलो|सुत्"),
    "family_relationships": _vp(
        "आमालाई फोन|गर्; बुबाको औषधि|ल्याउ; बहिनीलाई गृहकार्य|सिकाउ; हजुरआमाको कथा|सुन्; काकाको घर|जा;"
        "भाइलाई स्कुल|पुर्‍याउ; छोरीको जन्मदिन|मनाउ; मामाघर|बस्; परिवारसँग खाना|खा; दिदीलाई उपहार|दि; नातागोतालाई|भेट्;"
        "भान्जालाई माया|गर्; घरको समस्या समाधान|गर्; बच्चालाई|सुताउ; विवाहको सल्लाह|गर्; ससुरालीबाट मिठाई|ल्याउ; पुरानो फोटो|हेर्"),
    "social_media": _vp(
        "नयाँ photo post|गर्; साथीको story|हेर्; comment को जवाफ|दि; रमाइलो video share|गर्; profile picture|फेर्;"
        "group मा message|पठाउ; live कार्यक्रम|हेर्; नयाँ page like|गर्; पुराना photo delete|गर्; छोटो reel|बनाउ;"
        "मिठो caption|लेख्; साथीलाई tag|गर्; notification बन्द|गर्; account को password|फेर्; भाइरल गीत|सुन्; नक्कली account report|गर्"),
    "messenger_chat": _vp(
        "message को reply|गर्; voice message|पठाउ; location|पठाउ; भेट्ने समय|मिलाउ; फोन|उठाउ; साथीलाई|सम्झाउ; घरको फोटो|पठाउ;"
        "एकैछिन|कुर्; घर पुगेको खबर|गर्; number save|गर्; फेरि call|गर्; ठेगाना|सोध्; खाजाको सल्लाह|गर्; ढिलो हुने कुरा|भन्;"
        "चाबी घरमै|छाड्; भोलिको plan|बनाउ"),
    "education_exams": _vp(
        "गृहकार्य|गर्; परीक्षाको तयारी|गर्; नेपाली निबन्ध|लेख्; गणितको सूत्र याद|गर्; पुस्तकालयबाट किताब|ल्याउ; शिक्षकलाई प्रश्न|सोध्;"
        "कक्षामा टिपोट|बनाउ; विज्ञानको पाठ|बुझ्; छात्रवृत्तिको फाराम|भर्; प्रयोगशालामा अभ्यास|गर्; इतिहासको किताब|पढ्;"
        "समूहमा छलफल|गर्; पुराना प्रश्नपत्र हल|गर्; कविता वाचन|गर्; अङ्ग्रेजी व्याकरण|सिक्; समयमै विद्यालय|पुग्; वादविवादमा भाग|लि"),
    "business_office": _vp(
        "meeting को समय|मिलाउ; मासिक प्रतिवेदन तयार|गर्; ग्राहकलाई इमेल|पठाउ; अर्को वर्षको बजेट|बनाउ; नयाँ कर्मचारी|राख्;"
        "बिल|जाँच्; सम्झौतामा हस्ताक्षर|गर्; client सँग कुरा|गर्; office को फाइल|मिलाउ; बिदाको निवेदन|दि; तलब|बुझ्;"
        "बैठकको निर्णय|लेख्; presentation|बनाउ; deadline|सार्; नयाँ योजना प्रस्तुत|गर्; साझेदारसँग छलफल|गर्; गोदामको सामान|गन्"),
    "shopping_finance": _vp(
        "बजारबाट तरकारी|किन्; नयाँ लुगा|किन्; पसलमा मोलमोलाइ|गर्; बिजुलीको बिल|तिर्; बैंकमा पैसा जम्मा|गर्; साहुको ऋण|तिर्;"
        "eSewa बाट पैसा|पठाउ; सामानको मूल्य|सोध्; खर्चको हिसाब|राख्; online बाट जुत्ता|मगाउ; कोठाको भाडा|तिर्; पुरानो साइकल|बेच्;"
        "बचत खाता|खोल्; छुटको सामान|रोज्; साथीसँग पैसा सापट|माग्; ATM बाट पैसा|झिक्; सुनको भाउ|बुझ्"),
    "technology_programming": _vp(
        "नयाँ code|लेख्; server restart|गर्; app को bug fix|गर्; database को backup|राख्; नयाँ software install|गर्; laptop मर्मत|गर्;"
        "GitHub मा code push|गर्; website को design|फेर्; ठूलो file download|गर्; wifi को password|हाल्; program test|गर्; Python|सिक्;"
        "error को कारण पत्ता|लगाउ; phone update|गर्; documentation|पढ्; API को जाँच|गर्; keyboard को setting|मिलाउ"),
    "agriculture_rural": _vp(
        "खेत|जोत्; असारमा धान|रोप्; बारीमा मल|हाल्; तरकारीको बिउ|छर्; गाईलाई घाँस|दि; कुलोबाट पानी|लगाउ; पाकेको मकै|भाँच्;"
        "बाख्रा|चराउ; आलु|खन्; आँगनमा धान|सुकाउ; सुन्तला|टिप्; गोठ सफा|गर्; डेरीमा दूध|बेच्; मेलापात|जा; काउलीको बेर्ना|सार्;"
        "कोदो|गोड्; बिहानै खेत|पुग्"),
    "health_fitness": _vp(
        "बिहान योग|गर्; समयमा औषधि|खा; अस्पताल|जा; डाक्टरलाई घाउ|देखाउ; रगत जाँच|गर्; मनतातो पानी|पिउ; हरियो सागपात|खा;"
        "आधा घण्टा|हिँड्; gym|जा; चिनीको मात्रा कम|गर्; राति चाँडै|सुत्; घरमै रक्तचाप|नाप्; खाना खाएर दाँत|माझ्; हल्का व्यायाम|गर्;"
        "घाउमा मलम|लगाउ; आँखा जाँच|गर्; ताजा फलफूल|खा"),
    "travel_transport": _vp(
        "बसको टिकट|काट्; पोखरा|जा; यात्राको झोला|मिलाउ; होटल बुक|गर्; बसपार्क|पुग्; मोटरसाइकल|चलाउ; बाटो|सोध्; ट्याक्सी|बोलाउ;"
        "अग्लो पहाड|चढ्; गाडीमा इन्धन|भर्; झ्यालतिरको सिटमा|बस्; पैदल यात्रा सुरु|गर्; नक्सा|हेर्; विमानस्थल|पुग्; लुम्बिनी|घुम्;"
        "डिक्कीमा सामान|राख्; जाम छलेर|हिँड्"),
    "nepali_literature": _vp(
        "वसन्तको कविता|लेख्; पुरानो उपन्यास|पढ्; मनको पीडा|लेख्; सम्झनाको गीत|गाउ; प्रकृतिको सौन्दर्य वर्णन|गर्; मौनताको भाषा|बुझ्;"
        "शब्दमा भावना|पोख्; जीवनको अर्थ|खोज्; हिमालको सुन्दरता|हेर्; विगतका पाना|पल्टाउ; आँखाको आँसु|लुकाउ; सपनाको संसार|बनाउ;"
        "एकान्तमा|बस्; मिठो गजल|सुनाउ; निबन्धको अन्तिम अनुच्छेद|लेख्; नदीको सुसेली|सुन्; साँझको आकाश|हेर्"),
    "news_journalism": _vp(
        "नयाँ नियम लागू|गर्; घटनाको छानबिन सुरु|गर्; राहत सामग्री|पठाउ; प्रेस विज्ञप्ति जारी|गर्; मूल्यवृद्धिको विरोध|गर्;"
        "मुख्य सडक विस्तार|गर्; निर्वाचनको मिति|तोक्; प्रभावित क्षेत्रको भ्रमण|गर्; प्रतिवेदन सार्वजनिक|गर्; खानेपानी योजना अगाडि|बढाउ;"
        "पत्रकारलाई जानकारी|दि; कार्यक्रम स्थगित|गर्; विद्यालय भवनको शिलान्यास|गर्; सहमतिको प्रयास|गर्; बाढीपीडितलाई सहयोग|गर्;"
        "अनुसन्धान अगाडि|बढाउ; अवैध सामान बरामद|गर्"),
    "government_admin": _vp(
        "नागरिकताको निवेदन|दि; वार्षिक कर|तिर्; जन्मदर्ता|गर्; सिफारिस पत्र|लि; भरेको फाराम|बुझाउ; कागजात प्रमाणित|गर्; राजस्व|बुझाउ;"
        "गुनासो दर्ता|गर्; घरको नक्सा पास|गर्; सार्वजनिक सूचना प्रकाशित|गर्; राहदानीको आवेदन|दि; मतदाता नामावली अद्यावधिक|गर्;"
        "अनुमतिपत्र नवीकरण|गर्; सार्वजनिक सुनुवाइ|गर्; वडाको बजेट स्वीकृत|गर्; जग्गाको कित्ताकाट|गर्; विवरण सच्याउन निवेदन|दि"),
    "festivals_culture": _vp(
        "रातो टीका|लगाउ; सेलरोटी|पकाउ; तिहारमा दियो|बाल्; बिहानै मन्दिर|जा; घरमा पूजा|गर्; घटस्थापनामा जमरा|राख्; साथीसँग देउसी|खेल्;"
        "लिङ्गे पिङ|खेल्; आफन्तलाई निम्तो|दि; रङ्गीचङ्गी चङ्गा|उडाउ; नयाँ लुगा|लगाउ; मालाको फूल|टिप्; प्रसाद|बाँड्; एकादशीको व्रत|बस्;"
        "परम्परागत नाच|हेर्; झिलिमिली बत्तीले घर|सजाउ; ठूलाबडाको आशीर्वाद|लि"),
    "regional_expressions": _vp(
        "मेलामा नाच|हेर्; तातो ढिँडो|खा; गुन्द्रुकको झोल|पकाउ; घट्टमा मकै|पिस्; डोकोमा भारी|बोक्; चौतारीमा|बस्; ठाडो उकालो|चढ्;"
        "भीरको घाँस|काट्; जङ्गलबाट दाउरा|ल्याउ; तोङ्बा|पिउ; हाट|जा; पाखामा कोदो|रोप्; पँधेरोबाट पानी|ल्याउ; मादल|बजाउ; दोहोरी|गाउ;"
        "अगेनामा आगो|बाल्; डाँडामाथि|पुग्"),
    "colloquial_nepali": _vp(
        "चोकमा गफ|गर्; चिया पसलमा|बस्; मस्तले|सुत्; बेकारमा पैसा|उडाउ; झुटो कुरा|गर्; साथीलाई|जिस्क्याउ; पिरो खाजा|खा;"
        "नयाँ फिलिम|हेर्; त्यत्तिकै समय|बिताउ; हतार हतार काम|सक्; घाम लागेपछि मात्र|उठ्; पसलेसँग उधारो|माग्; हावा कुरा|गर्;"
        "तातो मःमः|खा; दिनभरि मोबाइल|चलाउ; साथीको बाइक|चलाउ; पुल्चोकतिर|घुम्"),
    "formal_informal": _vp(
        "कार्यक्रममा भाग|लि; निमन्त्रणा स्वीकार|गर्; आवश्यक जानकारी उपलब्ध|गराउ; धन्यवाद व्यक्त|गर्; ढिलाइका लागि क्षमा|माग्;"
        "विस्तृत विवरण पेस|गर्; अनुरोध स्वीकार|गर्; समयमै उपस्थिति|जनाउ; रचनात्मक सुझाव|दि; लिखित प्रतिक्रिया|पठाउ; आर्थिक सहयोग|गर्;"
        "सम्मान प्रकट|गर्; औपचारिक पत्र|लेख्; हार्दिक शुभकामना|दि; सभाको अध्यक्षता|गर्; स्वागत भाषण|गर्"),
    "questions_commands": _vp(
        "ढोका बन्द|गर्; बत्ती|निभाउ; यो सामान उता|सार्; मेरो कुरा|सुन्; यहाँ नाम|लेख्; लाइनमा|बस्; साबुनले हात|धु; झोला यहाँ|राख्;"
        "अगाडिको गेट|खोल्; साँचो|दि; टिभीको आवाज कम|गर्; पूरा ठेगाना|भन्; क्यामेरातिर|हेर्; फोहोर बाल्टिनमा|हाल्; पानीको धारा बन्द|गर्;"
        "एक गिलास पानी|ल्याउ; जुत्ता बाहिर|राख्"),
    "humour_idioms": _vp(
        "हावामा महल|बनाउ; गोहीको आँसु|झार्; आगोमा घिउ|थप्; साथीको खुट्टा|तान्; अर्काको कुरामा कान|थाप्; टुपी|कस्;"
        "अरूतिर औँला|ठड्याउ; आकाशको तारा|गन्; बालुवामा पानी|हाल्; एक कानले|सुन्; सानो कुराको पहाड|बनाउ; भैँसीअगाडि बिन|बजाउ;"
        "नचाहिने ठाउँमा नाक|घुसाउ; सुतेको बाघलाई|जगाउ"),
    "numbers_dates_units": _vp(
        "<n> किलो आलु|किन्; <small> किलोमिटर|हिँड्; <small> लिटर दूध|ल्याउ; <small> पटक फोन|गर्; <n> पाना|पढ्; <n> मिनेट व्यायाम|गर्;"
        "<n> जनालाई निम्तो|दि; <small> मिटर कपडा|किन्; <n> बोरा सिमेन्ट|मगाउ; <n> वटा अण्डा|उमाल्; <small> घण्टा काम|गर्; <small> रोपनी खेत|जोत्;"
        "<price> रुपैयाँ|तिर्; <price> रुपैयाँ बचत|गर्; <n> कप चिया|बेच्; <n> थान इँटा|बोक्; <n> वटा बोट|रोप्"),
    "names_places": _vp(
        "<place>|जा; <place>|घुम्; <name>लाई|भेट्; <place>मा|बस्; <place>बाट सामान|ल्याउ; <name>को घर|जा; <place>को फोटो|खिच्;"
        "<place>मा घर|किन्; <name>लाई चिठी|पठाउ; <place>को इतिहास|पढ्; <name>सँग कुरा|गर्; <place>मा होटल|खोल्; <place>को बस|चढ्;"
        "<name>लाई नमस्ते|भन्"),
    "mixed_nepali_english": _vp(
        "document print|गर्; ticket book|गर्; project submit|गर्; breakfast|खा; weekend को plan cancel|गर्; admission को form fill up|गर्;"
        "office बाट early leave|लि; नयाँ movie|हेर्; phone charge|गर्; online class|लि; exam को result|हेर्; doctor को appointment|लि;"
        "job को interview|दि; assignment complete|गर्; birthday को cake order|गर्; internet को bill pay|गर्; email check|गर्"),
}

CATEGORY_REGISTER = {
    "social_media": "informal", "messenger_chat": "informal", "colloquial_nepali": "informal", "humour_idioms": "informal",
    "education_exams": "educational", "business_office": "formal", "technology_programming": "technical",
    "nepali_literature": "literary", "news_journalism": "news", "government_admin": "formal", "formal_informal": "formal",
}
FORMAL_REGISTERS = frozenset({"formal", "news", "literary"})

# --- Fillers -----------------------------------------------------------------------------------

POOLS: Dict[str, Tuple[str, ...]] = {
    "name": tuple("राम सीता हरि गीता श्याम सरिता विष्णु लक्ष्मी कृष्ण सुनिता प्रकाश अनिता दीपक मीना सुरेश रीता रमेश कमला गोपाल "
                  "निर्मला विकास पूजा सन्तोष आशा नवीन शान्ता पेम्बा डोल्मा सङ्गीता अर्जुन".split()),
    "place": tuple("पोखरा चितवन धरान इलाम जुम्ला मुस्ताङ पाल्पा जनकपुर विराटनगर बुटवल नेपालगन्ज धनगढी गोरखा लुम्बिनी भक्तपुर ललितपुर "
                   "हेटौंडा दोलखा रसुवा बागलुङ म्याग्दी मनाङ डोल्पा धनकुटा भोजपुर ताप्लेजुङ बाँके दाङ सुर्खेत कैलाली झापा नुवाकोट "
                   "धादिङ लमजुङ तनहुँ स्याङ्जा".split()),
    "month": tuple("वैशाख जेठ असार साउन भदौ असोज कात्तिक मंसिर पुस माघ फागुन चैत".split()),
    "weekday": tuple("आइतबार सोमबार मङ्गलबार बुधबार बिहीबार शुक्रबार शनिबार".split()),
    "food": tuple("मःमः चाउमिन सेलरोटी ढिँडो गुन्द्रुक दालभात खिर हलुवा समोसा चटपटे पानीपुरी थुक्पा सुकुटी अचार चाकु".split()),
    "crop": tuple("धान मकै गहुँ कोदो आलु तोरी मुसुरो अदुवा अलैंची सुन्तला फापर जौ उखु काउली".split()),
    "festival": tuple("दशैँ तिहार तीज छठ ल्होसार माघी होली फागु साकेला गाईजात्रा इन्द्रजात्रा".split()),
    "subject": tuple("गणित विज्ञान नेपाली सामाजिक अङ्ग्रेजी इतिहास भूगोल अर्थशास्त्र लेखा रसायन".split()),
    "body": tuple("टाउको पेट घुँडा ढाड आँखा कान घाँटी दाँत काँध".split()),
    "item": tuple("किताब छाता जुत्ता झोला घडी चस्मा टोपी कुर्सी स्वेटर बोतल साइकल कम्बल गिलास ऐना".split()),
    "relation": tuple("आमा बुबा दाइ दिदी भाइ बहिनी काका काकी मामा माइजू फुपू हजुरआमा हजुरबुबा साथी छिमेकी".split()),
    "device": tuple("laptop phone printer router keyboard charger tablet monitor mouse headphone".split()),
    "app": tuple("WhatsApp Facebook YouTube Instagram TikTok Viber Messenger Telegram Gmail Zoom".split()),
    "techword": tuple("server database website login API backup deployment network browser firewall".split()),
    "url": ("https://projectakshar.org", "https://example.com/notice", "https://example.org/form", "www.example.com",
            "https://example.com/result", "https://example.org/help"),
    "email": ("info@example.com", "help@example.org", "result@example.com", "office@example.org"),
    "handle": ("@akshar_np", "@nepali_lekhak", "@ghumante", "@khabar_np", "@sathi_123", "@pahadi_vlog"),
    "file": ("report.pdf", "notes.txt", "main.py", "index.js", "data.csv", "config.json"),
    "adj": tuple("राम्रो नराम्रो महँगो सस्तो पुरानो ठूलो सानो झुर बबाल गजब".split()),
}

# Loanwords as they are written in Devanagari. The fully Nepali alternative of a mixed sentence is
# made from these, and the validator uses them to recognise an English word that was converted.
LOANWORDS: Dict[str, str] = {
    "account": "अकाउन्ट", "api": "एपीआई", "app": "एप", "appointment": "अपोइन्टमेन्ट", "assignment": "असाइनमेन्ट", "atm": "एटीएम",
    "backup": "ब्याकअप", "balance": "ब्यालेन्स", "battery": "ब्याट्री", "bill": "बिल", "birthday": "बर्थडे", "book": "बुक",
    "breakfast": "ब्रेकफास्ट", "browser": "ब्राउजर", "bug": "बग", "cake": "केक", "call": "कल", "cancel": "क्यान्सिल", "caption": "क्याप्सन",
    "charge": "चार्ज", "charger": "चार्जर", "check": "चेक", "class": "क्लास", "client": "क्लाइन्ट", "code": "कोड", "comment": "कमेन्ट",
    "data": "डाटा", "database": "डाटाबेस", "deadline": "डेडलाइन", "delete": "डिलिट", "design": "डिजाइन", "doctor": "डाक्टर",
    "document": "डकुमेन्ट", "download": "डाउनलोड", "email": "इमेल", "error": "एरर", "exam": "एक्जाम", "facebook": "फेसबुक",
    "file": "फाइल", "form": "फाराम", "group": "ग्रुप", "gym": "जिम", "headphone": "हेडफोन", "install": "इन्स्टल", "internet": "इन्टरनेट",
    "interview": "अन्तर्वार्ता", "job": "जब", "keyboard": "किबोर्ड", "laptop": "ल्यापटप", "like": "लाइक", "live": "लाइभ",
    "location": "लोकेसन", "login": "लगइन", "meeting": "मिटिङ", "message": "मेसेज", "monitor": "मनिटर", "mouse": "माउस",
    "movie": "मुभी", "network": "नेटवर्क", "notification": "नोटिफिकेसन", "number": "नम्बर", "office": "अफिस", "online": "अनलाइन",
    "order": "अर्डर", "page": "पेज", "password": "पासवर्ड", "phone": "फोन", "photo": "फोटो", "plan": "प्लान", "post": "पोस्ट",
    "presentation": "प्रिजेन्टेसन", "print": "प्रिन्ट", "printer": "प्रिन्टर", "profile": "प्रोफाइल", "program": "प्रोग्राम",
    "project": "प्रोजेक्ट", "reel": "रिल", "reply": "रिप्लाई", "report": "रिपोर्ट", "restart": "रिस्टार्ट", "result": "रिजल्ट",
    "router": "राउटर", "save": "सेभ", "server": "सर्भर", "setting": "सेटिङ", "share": "सेयर", "software": "सफ्टवेयर",
    "story": "स्टोरी", "submit": "सबमिट", "tablet": "ट्याब्लेट", "tag": "ट्याग", "test": "टेस्ट", "ticket": "टिकट", "update": "अपडेट",
    "video": "भिडियो", "website": "वेबसाइट", "weekend": "विकेन्ड", "wifi": "वाइफाइ", "youtube": "युट्युब", "slow": "स्लो",
    "bro": "ब्रो", "sorry": "सरी", "ok": "ओके", "time": "टाइम", "gate": "गेट", "traffic": "ट्राफिक", "jam": "जाम",
}

# --- Frames: (category, Unicode, Roman or "") --------------------------------------------------
# A Roman text makes the frame Roman-first: it is typed the way people chat, not derived.

FRAMES: Tuple[Tuple[str, str, str], ...] = (
    ("everyday_conversation", "<relation>, आज घरमा <food> पाकेको छ, आउनुहोस् है।", ""),
    ("everyday_conversation", "मेरो <item> कता राख्यौ? बिहानदेखि खोजेको खोज्यै छु।", "mero <item> kata rakhyau? bihana dekhi khojeko khojyai chu"),
    ("everyday_conversation", "यो <item> त साह्रै <adj> रहेछ नि।", ""),
    ("everyday_conversation", "<weekday> बिहान पानी पर्‍यो भने म बाहिर निस्कन्नँ।", ""),
    ("everyday_conversation", "सन्चै हुनुहुन्छ? धेरै दिनपछि <place>मा देखेँ त।", "sanchai hunuhunxa? dherai din pachi <place> ma dekhe ta"),
    ("everyday_conversation", "आज <food> खाऊँ कि <food2> खाऊँ, अन्योल भयो।", ""),
    ("family_relationships", "<relation>ले मलाई <item> किनिदिनुभयो, साह्रै खुसी लाग्यो।", ""),
    ("family_relationships", "<relation>, तपाईंको <body> अझै दुख्छ?", "<relation> tapai ko <body> ajhai dukhxa?"),
    ("family_relationships", "<weekday> <relation>को घरमा जम्मा हुने कुरा छ, सबै आउनुपर्छ।", ""),
    ("family_relationships", "<relation> र <relation2> <place> जानुभएको छ, घरमा म एक्लै छु।", ""),
    ("family_relationships", "<name>लाई सानैदेखि <relation>ले हुर्काउनुभएको हो।", ""),
    ("social_media", "<app> मा <handle> लाई follow गर, video एकदम <adj> छ।", "<app> ma <handle> lai follow gara, video ekdam <adj> cha"),
    ("social_media", "<place>को यो photo त गजब आएछ, wallpaper बनाउँछु।", "<place> ko yo photo ta gajab aayecha, wallpaper banauchu"),
    ("social_media", "<app> चलाउँदा चलाउँदै रातको <hour> बजिसकेछ।", ""),
    ("social_media", "मेरो <app> account hack भयो, अनौठो message आए नखोल्नु है।", "mero <app> account hack bhayo, anautho message aaye nakholnu hai"),
    ("social_media", "<handle> को पछिल्लो post मा <n> वटा comment आएछ।", ""),
    ("messenger_chat", "ओइ <name>, <hour> बजेतिर <place> चोकमा भेटौँ न।", "oi <name>, <hour> baje tira <place> chowk ma bhetau na"),
    ("messenger_chat", "म अहिले busy छु, <n> मिनेटपछि call गर्छु है।", "ma ahile busy xu, <n> min pachi call garchu hai"),
    ("messenger_chat", "<name> कहाँ पुग्यौ? हामी सबै कुरिरहेका छौँ।", "<name> kaha pugyau? hami sabai kuriraheka xau"),
    ("messenger_chat", "file <email> मा पठाइदेऊ न, <app> मा खुलेन।", "file <email> ma pathaideu na, <app> ma khulena"),
    ("messenger_chat", "के छ हालखबर? <festival>मा घर आउने कि नआउने?", "k xa halkhabar? <festival> ma ghar aaune ki naaune?"),
    ("messenger_chat", "अघि किन phone उठाएनौ <name>?", "aghi kina phone uthayenau <name>?"),
    ("education_exams", "<subject>को परीक्षा <month> <day> गते बिहान <hour> बजे सुरु हुन्छ।", ""),
    ("education_exams", "मलाई <subject> भन्दा <subject2> सजिलो लाग्छ।", "malai <subject> bhanda <subject2> sajilo lagcha"),
    ("education_exams", "नतिजा <url> मा हेर्न सकिन्छ, symbol number तयार राख।", "natija <url> ma herna sakincha, symbol number tayar rakha"),
    ("education_exams", "सर, <subject>को <n> औँ पाठ फेरि बुझाइदिनुहोस् न।", ""),
    ("education_exams", "<name>ले <subject>मा <n> अङ्क ल्यायो।", ""),
    ("business_office", "बैठक <weekday> बिहान <hour> बजे सर्‍यो, सबैलाई खबर गर्नुहोला।", ""),
    ("business_office", "<file> <email> मा पठाइदिनुहोला, म आजै हेर्छु।", "<file> <email> ma pathaidinuhola, ma aajai herchu"),
    ("business_office", "<month> महिनाको हिसाबमा <price> रुपैयाँ फरक पर्‍यो।", ""),
    ("business_office", "<name>जी, <place> शाखाको प्रतिवेदन कहिले आउँछ?", ""),
    ("business_office", "ग्राहकले <n> थान <item> फिर्ता पठाउनुभयो।", ""),
    ("shopping_finance", "दाइ, यो <item> कति हो? <price> मा दिनुहोस् न।", "dai yo <item> kati ho? <price> ma dinus na"),
    ("shopping_finance", "<price> रुपैयाँ त धेरै महँगो भयो, अलि घटाउनुहोस्।", ""),
    ("shopping_finance", "<item> र <item2> दुवै लिए कति छुट हुन्छ?", ""),
    ("shopping_finance", "eSewa मा <price> रुपैयाँ load गरिदिनुहोस् है।", "esewa ma <price> rupaiya load garidinus hai"),
    ("shopping_finance", "<place>को पसलमा <item> सस्तोमा पाइन्छ रे।", ""),
    ("technology_programming", "मेरो <device> अचानक बन्द भयो, warranty बाँकी नै छ।", "mero <device> achanak banda bhayo, warranty baki nai cha"),
    ("technology_programming", "<file> मा syntax error छ, एक पटक हेरिदेऊ न।", "<file> ma syntax error cha, ek patak herideu na"),
    ("technology_programming", "<techword> down भएकाले <url> खुलिरहेको छैन।", ""),
    ("technology_programming", "<app> को नयाँ version ले <device> को battery छिटो सकाउँछ।", ""),
    ("technology_programming", "<techword> को सेटिङ फेरेपछि <device> फेरि start गर्नुहोस्।", ""),
    ("agriculture_rural", "यसपालि <crop> राम्रो फलेको छ, तर <crop2>मा किरा लाग्यो।", ""),
    ("agriculture_rural", "हाम्रो गाउँमा <crop> रोप्ने बेला भयो।", "hamro gau ma <crop> ropne bela bhayo"),
    ("agriculture_rural", "<place>तिर <crop>को भाउ प्रतिकिलो <n> रुपैयाँ पुगेछ।", ""),
    ("agriculture_rural", "असिनाले <n> रोपनीको <crop> सखाप पार्‍यो।", ""),
    ("health_fitness", "मेरो <body> <small> दिनदेखि दुखिरहेको छ, के गरूँ?", "mero <body> <small> din dekhi dukhiraheko cha, k garu?"),
    ("health_fitness", "<relation>को <body>को अपरेसन <weekday> हुँदै छ।", ""),
    ("health_fitness", "यो औषधि दिनको <small> पटक खाना खाएपछि खानुहोस्।", ""),
    ("health_fitness", "धेरै <food> खाएर <body> दुख्यो।", "dherai <food> khayera <body> dukhyo"),
    ("travel_transport", "<place>बाट <place2> जाने बस बिहान <hour> बजे छुट्छ।", ""),
    ("travel_transport", "<place> पुग्न अझै <n> किलोमिटर बाँकी छ।", "<place> pugna ajhai <n> km baki xa"),
    ("travel_transport", "पहिरोले <place> जाने बाटो बन्द छ रे, <weekday> मात्र खुल्छ।", ""),
    ("travel_transport", "<place>को टिकट <price> पर्छ भन्थे, साँचो हो?", "<place> ko ticket <price> parcha bhanthe, sacho ho?"),
    ("nepali_literature", "<place>को त्यो साँझ सम्झँदा आज पनि मन भारी हुन्छ।", ""),
    ("nepali_literature", "<month>को घामजस्तै उनको मुस्कान न्यानो थियो।", ""),
    ("nepali_literature", "<name> झ्यालमा उभिएर <month>को झरी हेरिरहनुभएको थियो।", ""),
    ("nepali_literature", "डाँडापारि घाम डुब्यो, <place>को बाटो भने अझै लामो थियो।", ""),
    ("nepali_literature", "हे मेरो <place>, तिम्रो माटोको सुगन्ध म कसरी बिर्सूँ?", ""),
    ("news_journalism", "<place>मा गएराति आएको बाढीले <n> घर डुबानमा परेका छन्।", ""),
    ("news_journalism", "<month> <day> गतेदेखि <place>मा महोत्सव सुरु हुने भएको छ।", ""),
    ("news_journalism", "<place>मा भएको सवारी दुर्घटनामा <small> जना घाइते भएका छन्।", ""),
    ("news_journalism", "<crop>को मूल्य <n> प्रतिशतले बढेको व्यवसायीहरूले बताएका छन्।", ""),
    ("news_journalism", "<place> र <place2> जोड्ने पुल <month>भित्र सम्पन्न हुने जनाइएको छ।", ""),
    ("government_admin", "<place> नगरपालिकाले <month> <day> गतेभित्र कर बुझाउन सूचना निकालेको छ।", ""),
    ("government_admin", "निवेदनसाथ <small> प्रति फोटो र नागरिकताको प्रतिलिपि संलग्न गर्नुहोला।", ""),
    ("government_admin", "online फाराम <url> मा भर्न सकिन्छ।", "online faram <url> ma bharna sakinchha"),
    ("government_admin", "वडा नम्बर <small>को कार्यालय <weekday> बन्द रहनेछ।", ""),
    ("festivals_culture", "<festival>को धेरै धेरै शुभकामना <name>!", "<festival> ko dherai dherai subhakamana <name>!"),
    ("festivals_culture", "यसपालि <festival>को बिदा <small> दिनको छ रे।", ""),
    ("festivals_culture", "<festival>मा हाम्रोतिर <food> खाने चलन छ।", "<festival> ma hamro tira <food> khane chalan xa"),
    ("festivals_culture", "<place>को <festival> हेर्न टाढाटाढाबाट मान्छे आउँछन्।", ""),
    ("regional_expressions", "के गर्दै हौ <name>, <place>तिर नआउने भयौ त?", "k gardai hau <name>, <place> tira naaaune bhayau ta?"),
    ("regional_expressions", "हाम्रो <place>तिर त <food>लाई खुब मन पराउँछन् हौ।", ""),
    ("regional_expressions", "नाइँ, म त <festival>मा मात्र <place> झर्ने हो।", ""),
    ("regional_expressions", "लौ न नि, <crop> बेच्न <place> बजारसम्म पो जानुपर्‍यो।", ""),
    ("regional_expressions", "<place>तिरको बोली सुन्दै रमाइलो लाग्छ क्या।", "<place> tira ko boli sundai ramailo lagxa kya"),
    ("colloquial_nepali", "के हो यार, यति <adj> कुरा पनि थाहा छैन?", "k ho yar, yeti <adj> kura pani thaha xaina?"),
    ("colloquial_nepali", "<food> खान जाऔँ न, आज म खुवाउँछु।", "<food> khana jaau na, aaja ma khuwauchu"),
    ("colloquial_nepali", "त्यो <name> त जहिले पनि ढिलो आउँछ क्या।", "tyo <name> ta jaile pani dhilo aauxa kya"),
    ("colloquial_nepali", "अस्तिको <item> त <adj> पो निस्कियो।", ""),
    ("colloquial_nepali", "छोडिदे यार, <name>को कुरा पत्याएर हुन्न।", "xodide yar, <name> ko kura patyayera hunna"),
    ("formal_informal", "महोदय, <month> <day> गतेको कार्यक्रममा यहाँको उपस्थितिका लागि हार्दिक अनुरोध गर्दछु।", ""),
    ("formal_informal", "श्री <name>ज्यू, तपाईंको पत्र <weekday> प्राप्त भयो।", ""),
    ("formal_informal", "थप जानकारीका लागि <email> मा सम्पर्क गर्नुहोला।", "thap jankari ko lagi <email> ma samparka garnuhola"),
    ("formal_informal", "ए <name>, <weekday> फुर्सद छ कि छैन तिम्रो?", "e <name>, <weekday> fursad cha ki chaina timro?"),
    ("questions_commands", "<item> कहाँ राख्ने हो? छिटो भन न।", "<item> kaha rakhne ho? chito bhana na"),
    ("questions_commands", "<place>को मौसम आज कस्तो छ?", "<place> ko mausam aaja kasto xa?"),
    ("questions_commands", "<item> र <item2> मध्ये कुन चाहिन्छ?", ""),
    ("questions_commands", "<weekday> <hour> बजे alarm लगाइदेऊ।", "<weekday> <hour> baje alarm lagaideu"),
    ("questions_commands", "<relation>, <food> कसरी पकाउने सिकाउनुहोस् न।", ""),
    ("numbers_dates_units", "<month> <day> गते <weekday> बिहान <hour>:<minute> बजे आउनुहोला।", ""),
    ("numbers_dates_units", "<n> किलो <crop>को <price> रुपैयाँ भयो।", "<n> kilo <crop> ko <price> rupaiya bhayo"),
    ("numbers_dates_units", "मेरो उचाइ <small> फिट <small2> इन्च र तौल <n> किलो छ।", ""),
    ("numbers_dates_units", "आजको तापक्रम <n> डिग्री पुग्यो, हिजो <n2> मात्र थियो।", ""),
    ("numbers_dates_units", "विक्रम संवत् <year> मा <place>को जनसङ्ख्या धेरै कम थियो।", ""),
    ("names_places", "<name> र <name2> <place>का हुन्।", "<name> ra <name2> <place> ka hun"),
    ("names_places", "<place>देखि <place2>सम्म पैदल <small> घण्टा लाग्छ।", ""),
    ("names_places", "<name>को पुर्ख्यौली घर <place>मा छ, तर <place2>मा जन्मिएको हो।", ""),
    ("names_places", "अमेरिका बस्ने <name>ले <place>मा विद्यालय बनाइदिए।", ""),
    ("mixed_nepali_english", "मेरो <device> को battery चाँडै down हुन्छ, नयाँ किन्नुपर्ला।", "mero <device> ko battery chadai down huncha, naya kinnuparla"),
    ("mixed_nepali_english", "<weekday> को meeting postpone भयो, <hour> बजे Zoom मा join गर।", "<weekday> ko meeting postpone bhayo, <hour> baje Zoom ma join gara"),
    ("mixed_nepali_english", "यो <device> को price <price> हो, discount पनि छ।", "yo <device> ko price <price> ho, discount pani xa"),
    ("mixed_nepali_english", "traffic jam ले गर्दा <place> पुग्न late भयो, sorry है।", "traffic jam le garda <place> pugna late bhayo, sorry hai"),
    ("mixed_nepali_english", "please <file> print गरेर <name>लाई दिनुहोस्।", ""),
)

# Folk proverbs: common property, each used in a few settings.
PROVERBS: Tuple[str, ...] = (
    "नाच्न नजान्ने आँगन टेढो", "अचानोको पीर खुकुरीले जान्दैन", "हुने बिरुवाको चिल्लो पात", "आफू भलो त जगत् भलो",
    "काग कराउँदै गर्छ, पिना सुक्दै गर्छ", "बाँदरको हातमा नरिवल", "हात्ती आयो हात्ती आयो फुस्सा", "अँध्यारोमा ढुङ्गा हान्नु",
    "घाँटी हेरी हाड निल्नु", "जहाँ इच्छा त्यहाँ उपाय", "एक हातले ताली बज्दैन", "थोपा थोपा मिली सागर बन्छ",
    "अल्छी तिघ्रो स्वादे जिब्रो", "के खोज्छस् काना आँखो", "जोगी आएको देख्दा भैँसी तर्सियो", "मुखमा राम राम बगलीमा छुरा",
    "ढिलो होस् तर राम्रो होस्", "आकाशको फल आँखा तरी मर", "कुकुरको पुच्छर बाह्र वर्ष ढुङ्ग्रोमा", "गाई मारेर गधा पोस्नु",
    "जस्तो रोप्यो त्यस्तै फल्छ", "नजान्ने गाउँको बाटै नसोध्नू", "बोल्नेको पीठो बिक्छ, नबोल्नेको चामल पनि बिक्दैन",
    "सय खोला तर्नु जँघार मर्नु", "हतारको काम लतारपतार", "खाने मुखलाई जुँगाले छेक्दैन", "मान्छे चिन्नु सङ्गतले", "ज्यूँदाको जन्ती मर्दाको मलामी",
)
PROVERB_FRAMES: Tuple[str, ...] = (
    "<P> भनेको यही होला।", "हजुरआमा भन्नुहुन्थ्यो, <P>।", "<name>को हाल देख्दा <P> भन्ने उखान सम्झिएँ।", "<P>, बुझ्यौ त <name>?",
    "त्यसैले त भनिएको हो, <P>।", "यार <name>, <P> भन्थे, ठ्याक्कै त्यस्तै भयो!",
)

# Frames for vocabulary the lexicon knows only as a word: they ask about it, look it up, write it,
# so they stay sensible for any noun <N> or verb <Vn> <Vne> <Vnu>. (category, text)
NOUN_FRAMES: Tuple[Tuple[str, str], ...] = (
    ("education_exams", "आजको कक्षामा <N>को अर्थ लेख्न दिइएको थियो।"),
    ("education_exams", "परीक्षामा <N>को बारेमा प्रश्न सोधिएको थियो।"),
    ("education_exams", "<N> र <N2>को हिज्जे धेरै विद्यार्थीले बिगार्छन्।"),
    ("education_exams", "मिसले <N>लाई वाक्यमा प्रयोग गर्न भन्नुभयो।"),
    ("education_exams", "शब्दकोशमा <N>को ठीक अगाडि कुन शब्द आउँछ?"),
    ("nepali_literature", "कविले <N> शब्दलाई निकै मार्मिक ढङ्गले प्रयोग गरेका छन्।"),
    ("nepali_literature", "त्यो कथाको शीर्षक नै <N> राखिएको छ।"),
    ("nepali_literature", "उपन्यासको दोस्रो अध्यायमा <N>को प्रसङ्ग आउँछ।"),
    ("nepali_literature", "पुराना कवितामा <N> र <N2> जस्ता शब्द बारम्बार भेटिन्छन्।"),
    ("questions_commands", "<N> भनेको के हो, सजिलो भाषामा बताइदिनुहोस् न।"),
    ("questions_commands", "<N>लाई अङ्ग्रेजीमा के भनिन्छ?"),
    ("questions_commands", "के तिमीलाई <N>को अर्थ थाहा छ?"),
    ("questions_commands", "<N> शब्द कसरी लेख्ने, एक पटक देखाऊ त।"),
    ("regional_expressions", "हाम्रो गाउँतिर <N>लाई अर्कै नामले चिनिन्छ।"),
    ("regional_expressions", "<place>तिर <N> भनेपछि सबैले बुझ्छन्।"),
    ("regional_expressions", "हजुरबुबाको मुखबाट <N> शब्द धेरै सुनेको हुँ।"),
    ("colloquial_nepali", "<N> रे! यस्तो शब्द त पहिलो पटक सुनेँ यार।"),
    ("colloquial_nepali", "कसैले <N>को कुरा निकाल्यो कि गफ सकिँदैन।"),
    ("messenger_chat", "ए <name>, <N>को मतलब के हो? छिटो reply गर न।"),
    ("social_media", "आजको शब्द हो <N>, यसको अर्थ comment मा लेख्नुहोस्।"),
    ("news_journalism", "<N>सम्बन्धी विषयमा <place>मा छलफल गरिएको छ।"),
    ("news_journalism", "विज्ञहरूले <N>बारे थप अध्ययन आवश्यक रहेको बताएका छन्।"),
    ("government_admin", "मस्यौदामा <N> शब्दको परिभाषा थप्न सुझाव दिइएको छ।"),
    ("formal_informal", "प्रस्तुत लेखमा <N>का विविध पक्षबारे चर्चा गरिएको छ।"),
    ("technology_programming", "keyboard मा <N> type गर्दा गलत suggestion आयो।"),
    ("mixed_nepali_english", "मैले Google मा <N> search गरेँ, तर राम्रो result आएन।"),
    ("business_office", "प्रतिवेदनको <n> पृष्ठमा <N>को उल्लेख छुटेको छ।"),
    ("everyday_conversation", "हिजो रेडियोमा <N>को बारेमा कुरा भइरहेको थियो।"),
    ("family_relationships", "छोरीले <N> भनेको के हो भनेर सोधी, म अलमलिएँ।"),
)
VERB_FRAMES: Tuple[Tuple[str, str], ...] = (
    ("education_exams", "‘<Vnu>’ क्रियाबाट एउटा वाक्य बनाऊ।"),
    ("education_exams", "व्याकरणमा ‘<Vnu>’लाई कुन वर्गमा राखिन्छ?"),
    ("questions_commands", "यसरी <Vn> मिल्छ कि मिल्दैन?"),
    ("questions_commands", "‘<Vnu>’ र ‘<Vnu2>’ मा के फरक छ?"),
    ("colloquial_nepali", "यति चाँडै <Vn> कहाँ सजिलो छ र यार!"),
    ("colloquial_nepali", "मलाई त <Vn> पटक्कै आउँदैन।"),
    ("everyday_conversation", "अब फेरि <Vn> पर्ला जस्तो छ।"),
    ("everyday_conversation", "त्यसरी <Vnu> हुँदैन, बिस्तारै गर।"),
    ("nepali_literature", "कथामा ‘<Vnu>’ क्रियाले पात्रको स्वभाव देखाउँछ।"),
    ("regional_expressions", "हाम्रोतिर ‘<Vnu>’लाई अर्कै किसिमले भनिन्छ।"),
    ("family_relationships", "हजुरबुबाले <Vne> तरिका सिकाउनुभएको थियो।"),
    ("messenger_chat", "<Vnu>को अर्थ के हो <name>? मलाई थाहा भएन।"),
)

QUESTION_WORDS = ("किन", "कहिले", "कसरी")
CONNECTIVES = ("अनि", "त्यसपछि", "साथै")
OPENERS = ("यार", "सुन न", "ए साथी", "ओइ", "हेर न", "ल", "दाइ", "भाइ", "साथी")
CLOSERS = ("है", "नि", "क्या", "ल")


def all_verb_stems() -> List[str]:
    return sorted({stem for phrases in VERB_PHRASES.values() for _, stem in phrases})
