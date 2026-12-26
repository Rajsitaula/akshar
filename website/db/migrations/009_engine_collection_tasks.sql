-- 009_engine_collection_tasks.sql: more published tasks for all eight modes, so accepted answers
-- cover more of what the engines get wrong. Expand-only: rows are added to lab_tasks, and no table,
-- constraint or existing row is changed.
--
-- Written by hand for this project: not taken from any corpus, dictionary dump, benchmark set,
-- held-out evaluation set or the private literary archive. A published task is immutable, so a
-- change to one is a new version.
--
-- Voice prompts carry `kind`, which the Voice Lab shows and the dataset snapshot records:
--   nepali_sentence, numbers_words : `text` is Devanagari, read as written
--   romanized                      : `text` is Romanized Nepali; `reference` is the Nepali spoken
--   english                        : `text` is English, read in English
INSERT INTO lab_tasks (task_key, version, mode, payload, source_id, status, published_at)
SELECT k, 1, m, p::jsonb, 'akshar-starter', 'published', NOW()
FROM (VALUES
    ('engine-transliteration-01', 'transliteration', '{"roman":"bholi bihana hami pokhara tira laagdai chhau"}'),
    ('engine-transliteration-02', 'transliteration', '{"roman":"dudh ra dahi fridge bhitra raakhnu hola"}'),
    ('engine-transliteration-03', 'transliteration', '{"roman":"mero mobile ko battery sakina lagyo"}'),
    ('engine-transliteration-04', 'transliteration', '{"roman":"chhimeki kaka le kukhura palnu bhayeko chha"}'),
    ('engine-transliteration-05', 'transliteration', '{"roman":"tyo pustakalaya aitabar pani khulchha"}'),
    ('engine-transliteration-06', 'transliteration', '{"roman":"barsha yaam ma baato chiplo hunchha"}'),
    ('engine-transliteration-07', 'transliteration', '{"roman":"thorai chini haalera chiya pakaaidinus na"}'),

    ('engine-reverse-01', 'reverse_transliteration', '{"devanagari":"पानी उमालेर मात्र पिउनुहोस्।"}'),
    ('engine-reverse-02', 'reverse_transliteration', '{"devanagari":"हाम्रो टोलमा आज बत्ती गएको छ।"}'),
    ('engine-reverse-03', 'reverse_transliteration', '{"devanagari":"बहिनीले विद्यालयमा कविता सुनाई।"}'),
    ('engine-reverse-04', 'reverse_transliteration', '{"devanagari":"यो सामानको मूल्य कति पर्छ?"}'),
    ('engine-reverse-05', 'reverse_transliteration', '{"devanagari":"दसैँमा सबै जना घर फर्किन्छन्।"}'),
    ('engine-reverse-06', 'reverse_transliteration', '{"devanagari":"मेरो चस्मा टेबुलमाथि छुटेछ।"}'),

    ('engine-translation-01', 'translation', '{"sourceLang":"en","sourceText":"The bus was late because of the landslide."}'),
    ('engine-translation-02', 'translation', '{"sourceLang":"en","sourceText":"Could you speak a little more slowly, please?"}'),
    ('engine-translation-03', 'translation', '{"sourceLang":"en","sourceText":"We planted maize before the rains arrived."}'),
    ('engine-translation-04', 'translation', '{"sourceLang":"en","sourceText":"The clinic opens at nine in the morning."}'),
    ('engine-translation-05', 'translation', '{"sourceLang":"ne","sourceText":"उनले आफ्नो पुरानो साइकल भाइलाई दिइन्।"}'),
    ('engine-translation-06', 'translation', '{"sourceLang":"ne","sourceText":"आज बेलुका पानी पर्ने सम्भावना छ।"}'),
    ('engine-translation-07', 'translation', '{"sourceLang":"ne","sourceText":"मलाई यो फारम भर्न सहयोग गर्नुहोस्।"}'),

    ('engine-correction-01', 'word_correction', '{"observed":"आर्शिवाद"}'),
    ('engine-correction-02', 'word_correction', '{"observed":"प्रशाद"}'),
    ('engine-correction-03', 'word_correction', '{"observed":"सन्चय"}'),
    ('engine-correction-04', 'word_correction', '{"observed":"परिवारीक"}'),
    ('engine-correction-05', 'word_correction', '{"observed":"अत्याधीक"}'),
    ('engine-correction-06', 'word_correction', '{"observed":"कृषी"}'),
    ('engine-correction-07', 'word_correction', '{"observed":"स्वास्थ"}'),

    ('engine-suggestion-01', 'best_suggestion', '{"input":"gharma","offered":["घरमा","घर्मा","घरम"]}'),
    ('engine-suggestion-02', 'best_suggestion', '{"input":"nepali","offered":["नेपाली","नेपालि","नेपलि"]}'),
    ('engine-suggestion-03', 'best_suggestion', '{"input":"pradhanmantri","offered":["प्रधानमन्त्री","प्रधानमन्त्रि","प्रधानमंत्री"]}'),
    ('engine-suggestion-04', 'best_suggestion', '{"input":"gyan","offered":["ज्ञान","ग्यान","ग्याँन"]}'),
    ('engine-suggestion-05', 'best_suggestion', '{"input":"shree","offered":["श्री","श्रि","स्री"]}'),
    ('engine-suggestion-06', 'best_suggestion', '{"input":"timiharu","offered":["तिमीहरू","तिमिहरु","तिमीहरु"]}'),

    ('engine-sentence-01', 'sentence_improvement', '{"original":"उनीहरु भोली काठमाडौं आउदै छन।"}'),
    ('engine-sentence-02', 'sentence_improvement', '{"original":"मैले खाना खाए अनि सुते।"}'),
    ('engine-sentence-03', 'sentence_improvement', '{"original":"विद्यार्थीहरुले आफ्नो गृहकार्य समयमै बुझाउनु पर्दछ ।"}'),
    ('engine-sentence-04', 'sentence_improvement', '{"original":"म तपाईलाई फोन गर्छु भनेर सोचिरहेको थिए।"}'),
    ('engine-sentence-05', 'sentence_improvement', '{"original":"हामी सबैले वातावरण सफा राख्नु पर्ने हुन्छ रहेको छ।"}'),
    ('engine-sentence-06', 'sentence_improvement', '{"original":"दिदी बजार जानुभयो अनि तरकारी किनेर ल्यायो।"}'),

    ('engine-vocabulary-01', 'vocabulary_verify', '{"word":"ढिकी"}'),
    ('engine-vocabulary-02', 'vocabulary_verify', '{"word":"जाँतो"}'),
    ('engine-vocabulary-03', 'vocabulary_verify', '{"word":"मेलापात"}'),
    ('engine-vocabulary-04', 'vocabulary_verify', '{"word":"पर्म"}'),
    ('engine-vocabulary-05', 'vocabulary_verify', '{"word":"चौतारी"}'),
    ('engine-vocabulary-06', 'vocabulary_verify', '{"word":"भकारी"}'),
    ('engine-vocabulary-07', 'vocabulary_verify', '{"word":"ठेकी"}'),

    ('engine-voice-sentence-01', 'voice_prompt', '{"kind":"nepali_sentence","text":"काठमाडौँ उपत्यकामा बिहानैदेखि बाक्लो हुस्सु लागेको छ।","minSeconds":1,"maxSeconds":15}'),
    ('engine-voice-sentence-02', 'voice_prompt', '{"kind":"nepali_sentence","text":"अस्पताल जाने बाटो कुन हो, बताइदिनुहुन्छ?","minSeconds":1,"maxSeconds":15}'),
    ('engine-voice-sentence-03', 'voice_prompt', '{"kind":"nepali_sentence","text":"हाम्रो विद्यालयको वार्षिकोत्सव अर्को शुक्रबार हुँदै छ।","minSeconds":1,"maxSeconds":15}'),
    ('engine-voice-sentence-04', 'voice_prompt', '{"kind":"nepali_sentence","text":"खेतमा धान पाकेपछि सबै जना काट्न जान्छन्।","minSeconds":1,"maxSeconds":15}'),
    ('engine-voice-sentence-05', 'voice_prompt', '{"kind":"nepali_sentence","text":"कृपया आफ्नो पालो नआउन्जेल यहीँ पर्खनुहोस्।","minSeconds":1,"maxSeconds":15}'),

    ('engine-voice-numbers-01', 'voice_prompt', '{"kind":"numbers_words","text":"एक, दुई, तीन, चार, पाँच, छ, सात, आठ, नौ, दस","minSeconds":1,"maxSeconds":20}'),
    ('engine-voice-numbers-02', 'voice_prompt', '{"kind":"numbers_words","text":"पच्चीस, सैँतीस, उनन्पचास, बहत्तर, अन्ठानब्बे","minSeconds":1,"maxSeconds":20}'),
    ('engine-voice-numbers-03', 'voice_prompt', '{"kind":"numbers_words","text":"तीन सय पैँतालीस रुपैयाँ पचास पैसा","minSeconds":1,"maxSeconds":20}'),
    ('engine-voice-numbers-04', 'voice_prompt', '{"kind":"numbers_words","text":"दुई हजार बयासी साल वैशाख पन्ध्र गते","minSeconds":1,"maxSeconds":20}'),
    ('engine-voice-numbers-05', 'voice_prompt', '{"kind":"numbers_words","text":"साढे सात बजे, पौने नौ बजे, सवा दस बजे","minSeconds":1,"maxSeconds":20}'),

    ('engine-voice-romanized-01', 'voice_prompt', '{"kind":"romanized","text":"timro naam ke ho","reference":"तिम्रो नाम के हो?","minSeconds":1,"maxSeconds":15}'),
    ('engine-voice-romanized-02', 'voice_prompt', '{"kind":"romanized","text":"ma ek chhin pachhi phone garchhu","reference":"म एकछिन पछि फोन गर्छु।","minSeconds":1,"maxSeconds":15}'),
    ('engine-voice-romanized-03', 'voice_prompt', '{"kind":"romanized","text":"aaja khana ma ke pakyo","reference":"आज खानामा के पाक्यो?","minSeconds":1,"maxSeconds":15}'),
    ('engine-voice-romanized-04', 'voice_prompt', '{"kind":"romanized","text":"bholi bida bhayera gaun janchhu","reference":"भोलि बिदा भएर गाउँ जान्छु।","minSeconds":1,"maxSeconds":15}'),
    ('engine-voice-romanized-05', 'voice_prompt', '{"kind":"romanized","text":"yo baato kata pugchha","reference":"यो बाटो कता पुग्छ?","minSeconds":1,"maxSeconds":15}'),

    ('engine-voice-english-01', 'voice_prompt', '{"kind":"english","text":"Please send me the meeting link before ten o''clock.","minSeconds":1,"maxSeconds":15}'),
    ('engine-voice-english-02', 'voice_prompt', '{"kind":"english","text":"My phone is charging in the other room.","minSeconds":1,"maxSeconds":15}'),
    ('engine-voice-english-03', 'voice_prompt', '{"kind":"english","text":"The weather in the hills changes very quickly.","minSeconds":1,"maxSeconds":15}'),
    ('engine-voice-english-04', 'voice_prompt', '{"kind":"english","text":"I would like a cup of tea without sugar.","minSeconds":1,"maxSeconds":15}'),
    ('engine-voice-english-05', 'voice_prompt', '{"kind":"english","text":"Many people mix English words into everyday conversation.","minSeconds":1,"maxSeconds":15}')
) AS seed(k, m, p)
ON CONFLICT (task_key, version) DO NOTHING;

INSERT INTO schema_migrations (version) VALUES ('009_engine_collection_tasks.sql') ON CONFLICT (version) DO NOTHING;
