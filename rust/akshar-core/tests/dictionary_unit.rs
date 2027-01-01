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

//! End-to-end unit tests for Part 2 (`dictionary`) loaders, shipped assets,
//! eligibility policy, aliases, English engine, and AKLM language models.

use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::Arc;

use akshar_core::dictionary::{
    load_english_lexicon, load_language_model, load_nepali_lexicon, with_tier, AklmModel,
    TypingLanguageModel, TypingLanguageModelConfig, ENGLISH_CODE_SWITCH_WORDS,
};
use akshar_core::types::{
    Bytes, CandidateUse, EligibilityConfig, LexiconAliasKind, LexiconFeature, LexiconTier,
    FLAG_EXTENDED_VOCABULARY, FLAG_POSSIBLY_OFFENSIVE,
};

fn repo_root() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .parent()
        .expect("rust/")
        .parent()
        .expect("repo root")
        .to_path_buf()
}

#[test]
fn eligibility_policy_covers_tiers_offensive_and_personal() {
    let ne = load_nepali_lexicon(None, None, None, EligibilityConfig::default()).expect("load");
    let common_flags = with_tier(0, LexiconTier::Common);
    let rare_flags = with_tier(0, LexiconTier::Rare);
    let unverified_flags = with_tier(0, LexiconTier::Unverified);
    let misspelling_flags = with_tier(0, LexiconTier::Misspelling);
    let bound_flags = with_tier(0, LexiconTier::BoundMarker);
    let offensive_common = common_flags | FLAG_POSSIBLY_OFFENSIVE;

    // Common word is trusted everywhere.
    let e = ne.eligibility_of_flags(common_flags, LexiconFeature::Autocorrection, false, false);
    assert!(e.recognized && e.candidate_use == CandidateUse::Normal && !e.correctable);

    // Rare word is penalized for completion, never for next-word prediction, normal for lookup.
    assert_eq!(
        ne.eligibility_of_flags(rare_flags, LexiconFeature::WordCompletion, false, false)
            .candidate_use,
        CandidateUse::Penalized
    );
    assert_eq!(
        ne.eligibility_of_flags(rare_flags, LexiconFeature::NextWordPrediction, false, false)
            .candidate_use,
        CandidateUse::Never
    );
    assert_eq!(
        ne.eligibility_of_flags(rare_flags, LexiconFeature::DictionaryLookup, false, false)
            .candidate_use,
        CandidateUse::Normal
    );

    // Unverified word: exact-only for translit/lookup, penalized for voice, never elsewhere.
    assert_eq!(
        ne.eligibility_of_flags(
            unverified_flags,
            LexiconFeature::Transliteration,
            false,
            false
        )
        .candidate_use,
        CandidateUse::ExactOnly
    );
    assert_eq!(
        ne.eligibility_of_flags(
            unverified_flags,
            LexiconFeature::VoiceRecognition,
            false,
            false
        )
        .candidate_use,
        CandidateUse::Penalized
    );
    assert_eq!(
        ne.eligibility_of_flags(unverified_flags, LexiconFeature::GlideTyping, false, false)
            .candidate_use,
        CandidateUse::Never
    );

    // Bound marker: penalized for glide/completion, never for autocorrect/next-word.
    assert_eq!(
        ne.eligibility_of_flags(bound_flags, LexiconFeature::GlideTyping, false, false)
            .candidate_use,
        CandidateUse::Penalized
    );
    assert_eq!(
        ne.eligibility_of_flags(bound_flags, LexiconFeature::Autocorrection, false, false)
            .candidate_use,
        CandidateUse::Never
    );

    // Misspelling: not recognized, correctable in autocorrection.
    let ms = ne.eligibility_of_flags(
        misspelling_flags,
        LexiconFeature::Autocorrection,
        false,
        false,
    );
    assert!(!ms.recognized && ms.candidate_use == CandidateUse::Never && ms.correctable);

    // Offensive cap when allow_offensive = false vs true.
    assert_eq!(
        ne.eligibility_of_flags(
            offensive_common,
            LexiconFeature::Transliteration,
            false,
            false
        )
        .candidate_use,
        CandidateUse::ExactOnly
    );
    assert_eq!(
        ne.eligibility_of_flags(
            offensive_common,
            LexiconFeature::WordCompletion,
            false,
            false
        )
        .candidate_use,
        CandidateUse::Never
    );
    assert_eq!(
        ne.eligibility_of_flags(
            offensive_common,
            LexiconFeature::WordCompletion,
            true,
            false
        )
        .candidate_use,
        CandidateUse::Normal
    );

    // Personal outranks tier (even misspelling) while respecting offensive cap.
    let p_ms = ne.eligibility_of_flags(
        misspelling_flags,
        LexiconFeature::Autocorrection,
        false,
        true,
    );
    assert!(p_ms.recognized && p_ms.candidate_use == CandidateUse::Normal);
    let p_off = ne.eligibility_of_flags(
        offensive_common,
        LexiconFeature::WordCompletion,
        false,
        true,
    );
    assert_eq!(p_off.candidate_use, CandidateUse::Never);

    // Tiers off ablation mode.
    let ne_off = load_nepali_lexicon(
        None,
        None,
        None,
        EligibilityConfig {
            tiers_enabled: false,
            ..EligibilityConfig::default()
        },
    )
    .expect("load tiers off");
    let ms_off = ne_off.eligibility_of_flags(
        misspelling_flags,
        LexiconFeature::Autocorrection,
        false,
        false,
    );
    assert!(ms_off.recognized && ms_off.candidate_use == CandidateUse::Normal);
    let ext_off = ne_off.eligibility_of_flags(
        FLAG_EXTENDED_VOCABULARY,
        LexiconFeature::WordCompletion,
        false,
        false,
    );
    assert_eq!(ext_off.candidate_use, CandidateUse::Penalized);
}

#[test]
fn shipped_assets_load_and_answer_core_queries() {
    let dict_dir = repo_root().join("app/src/main/assets/ime/dict");
    let lm_path =
        repo_root().join("app/src/main/assets/ime/lm/ne_NP/open-sa/ne-open-sa-3g-p1e-6g.aklm");
    if !dict_dir.join("ne_NP/akshar_ne_v1.akd").is_file() || !lm_path.is_file() {
        eprintln!("SKIP shipped_assets_load_and_answer_core_queries: assets absent");
        return;
    }

    let akd_bytes = std::fs::read(dict_dir.join("ne_NP/akshar_ne_v1.akd")).expect("akd");
    let aliases =
        std::fs::read_to_string(dict_dir.join("ne_NP/akshar_ne_aliases_v1.tsv")).expect("aliases");
    let roman =
        std::fs::read_to_string(dict_dir.join("ne_NP/akshar_ne_roman_v1.tsv")).expect("roman");
    let en_tsv = std::fs::read_to_string(dict_dir.join("en_US/akshar_en_v1.tsv")).expect("en_tsv");
    let names = std::fs::read_to_string(dict_dir.join("names/akshar_names_v1.txt")).expect("names");
    let lm_bytes = std::fs::read(&lm_path).expect("aklm");

    let ne = load_nepali_lexicon(
        Some(Bytes::from_vec(akd_bytes)),
        Some(&aliases),
        Some(&roman),
        EligibilityConfig::default(),
    )
    .expect("load nepali");
    assert!(ne.word_count() > 100_000);
    assert!(ne.contains("नमस्ते"));
    assert!(ne.contains("नेपाल"));
    assert!(ne.has_record("नेपाल"));
    assert_eq!(
        ne.listed_roman_spellings("stadium")
            .first()
            .map(String::as_str),
        Some("स्टेडियम")
    );
    let alias = ne
        .alias_of("गऱ्यो")
        .or_else(|| ne.alias_of("उजार्यो"))
        .expect("eyelash alias");
    assert_eq!(alias.kind, LexiconAliasKind::Eyelash);
    assert!(!ne.words_with_prefix("नेप", 10).is_empty());
    assert!(!ne.lookup_roman_loose("namaste", 10).is_empty());
    assert!(!ne.lookup_roman_skeleton("nmst", 10).is_empty());
    assert!(!ne.roman_prefix_entries("nep", 10, true).is_empty());
    assert!(!ne.lookup_deva_skeleton("नमसत", 10).is_empty());
    assert!(!ne.misspelled_words("namte").is_empty());
    assert!(!ne.swipe_entries(100, 5, false).is_empty());
    assert_eq!(ne.romanization_of("नमस्ते").as_deref(), Some("namaste"));

    let en = load_english_lexicon(Some(&en_tsv), Some(&names)).expect("load english");
    assert!(en.size() > 50_000);
    assert!(en.is_known_word("hello"));
    assert!(en.is_known_word("Jane"));
    assert!(!en.is_known_word("jane"));
    assert!(en.is_mixed_case_name("eSewa"));
    assert!(en.is_mixed_case_name("ESewa"));
    assert!(!en.is_mixed_case_name("esewa"));
    assert!(ENGLISH_CODE_SWITCH_WORDS.binary_search(&"github").is_ok());

    let cands = en
        .suggest("teh", None, 5, false, true, None)
        .expect("suggest teh");
    assert_eq!(cands[0].text, "the");
    assert!(cands[0].is_auto_commit);
    assert_eq!(cands[1].text, "teh");
    assert!(cands[1].is_verbatim);

    let spell = en
        .spell_check("recieve", None, 3, false, None)
        .expect("spell_check");
    assert!(spell.iter().any(|w| w == "receive"));

    let lm = load_language_model(&[Bytes::from_vec(lm_bytes.clone())]).expect("load lm");
    assert_eq!(lm.order(), 3);
    assert!(lm.vocabulary_size() >= 50_000);
    let nepal_id = lm.word_id("नेपाल");
    assert!(nepal_id >= 5);
    assert_eq!(lm.word_of(nepal_id).as_deref(), Some("नेपाल"));
    let st = lm.next_state(lm.start_state(), nepal_id);
    let preds = lm.predict(st, 5);
    assert_eq!(preds.len(), 5);

    // TypingLanguageModel helper smoke check.
    let concrete_lm = AklmModel::load(Bytes::from_vec(lm_bytes), true).expect("concrete lm");
    let typing = TypingLanguageModel::new(
        &concrete_lm,
        TypingLanguageModelConfig {
            roman_context_weight: 0.25,
            ..TypingLanguageModelConfig::default()
        },
    );
    let st_after = typing.state_after(None, Some("नेपाल"));
    assert_ne!(st_after, TypingLanguageModel::NO_HISTORY);
    let mut scores = HashMap::new();
    scores.insert(preds[0].word.clone(), 1.0);
    scores.insert(String::from("नमस्ते"), 1.0);
    typing.add_context_evidence(&mut scores, Some("नेपाल"), None);
    assert!(scores[&preds[0].word] >= 1.0);
    let _ = typing.replacement_stands("नमस्ते", "नेपाल", Some("मेरो"), None);
}

#[test]
fn english_from_tsv_matches_from_rows_on_edge_cases() {
    use akshar_core::dictionary::{parse_dictionary_tsv, EnglishLexicon, MixedCaseNames};
    use akshar_core::traits::EnglishLexiconStore;

    let cases = [
        "\u{FEFF}# akshar-dict-v1 locale=en-US\r\n\
         word\tfreq\tflags\r\n\
         Apple\t100\t16\r\n\
         Apple\t200\t36\r\n\
         apple\t50\t1\r\n\
         Banana\t128\t0\r\n\
         BANANA\t255\t0\r\n\
         don't\t150\t0\r\n\
         co-op\r\n\
           zebra  \t10\t0\r\n",
        "नेपाल\t100000\t0\n\
         hello   5000   0\n\
         Hello\t500\t1\n\
         world\n\
         world\t2000\t0\n\
         Zero\t0\t-3\n\
         Neg\t-10\t0\n",
        "\u{FEFF}# comments only\n\n   \n",
    ];
    let queries = [
        "apple", "Apple", "banana", "Banana", "don't", "co-op", "zebra", "hello", "Hello", "world",
        "zero", "Zero", "neg", "Neg", "the",
    ];
    for tsv in cases {
        let fast = EnglishLexicon::from_tsv(tsv, "", "");
        let rows = parse_dictionary_tsv(tsv, 100, None);
        let reference = EnglishLexicon::from_rows(&rows, &[], MixedCaseNames::empty());
        assert_eq!(
            fast.uses_built_in_starter(),
            reference.uses_built_in_starter()
        );
        assert_eq!(fast.size(), reference.size());
        assert_eq!(fast.top_words(100, true), reference.top_words(100, true));
        assert_eq!(fast.top_words(100, false), reference.top_words(100, false));
        for q in queries {
            assert_eq!(
                fast.is_known_word(q),
                reference.is_known_word(q),
                "known({q})"
            );
            assert_eq!(fast.frequency_of(q), reference.frequency_of(q), "freq({q})");
            assert_eq!(
                fast.is_possibly_offensive(q),
                reference.is_possibly_offensive(q),
                "off({q})"
            );
            let pfx: String = q.chars().take(2).collect();
            assert_eq!(
                fast.words_with_prefix(&pfx, 10, true),
                reference.words_with_prefix(&pfx, 10, true),
                "prefix({pfx})"
            );
            assert_eq!(
                fast.suggest(q, None, 5, false, true, None).unwrap(),
                reference.suggest(q, None, 5, false, true, None).unwrap(),
                "suggest({q})"
            );
        }
    }
}

#[test]
fn sorted_lines_mixed_case_names_and_misspelling_edge_cases() {
    use akshar_core::dictionary::{parse_dictionary_tsv, CoreLexicon, MixedCaseNames, SortedLines};
    use akshar_core::traits::NepaliLexiconStore;

    // SortedLinesTest
    let lines = SortedLines::from_text("# header\nab\tx\nabc\ty z\nb\nbcd\tw");
    for key in ["ab", "abc", "b", "bcd"] {
        assert!(lines.contains(key), "{key}");
    }
    for key in ["", "a", "abcd", "bc", "c", "# header", "header", "x"] {
        assert!(!lines.contains(key), "{key}");
    }
    assert_eq!(lines.value_of("ab"), Some("x"));
    assert_eq!(lines.value_of("abc"), Some("y z"));
    assert_eq!(lines.value_of("bcd"), Some("w"));
    assert_eq!(lines.value_of("a"), None);
    for empty in ["", "# header", "# header\n"] {
        let sl = SortedLines::from_text(empty);
        assert!(sl.is_empty());
        assert!(!sl.contains("a"));
    }

    // MixedCaseNamesTest
    let list = [
        "DishHome",
        "McDonald",
        "WorldLink",
        "YouTube",
        "connectIPS",
        "eSewa",
        "iPhone",
    ];
    let names = MixedCaseNames::from_text(&format!("# header\n# second\n{}\n", list.join("\n")));
    for name in list {
        assert!(names.contains(name), "{name}");
    }
    for other in [
        "", "e", "esewa", "ESEWA", "eSewaa", "eSew", "YouTub", "Youtube", "zZz", "aAa", "header",
        "e-Sewa",
    ] {
        assert!(!names.contains(other), "{other}");
    }
    assert!(names.contains("ESewa"));
    assert!(names.contains("IPhone"));
    assert!(!names.contains("WORLDLink"));
    assert!(MixedCaseNames::from_text("eSewa").contains("eSewa"));

    // MisspelledWordTest
    let lex = CoreLexicon::starter();
    assert!(lex.misspelled_words("namte")[0].is_confident);
    assert!(!lex.misspelled_words("maste").iter().any(|m| m.is_confident));
    assert!(lex.misspelled_words("ma").is_empty());
    assert!(lex.misspelled_words("").is_empty());
    assert!(!lex
        .misspelled_words("xetri")
        .iter()
        .any(|m| m.entry.word == "क्षेत्र"));

    // AksharDictionaryLoader scaling test
    let tsv = "# akshar-dict-v1 locale=ne-NP\nको\t255\t0\nतपाई\t172\t2\nदुर्लभ\t108\t0\n";
    let rows = parse_dictionary_tsv(tsv, 100, None);
    let freqs: Vec<u16> = rows.iter().map(|r| r.frequency).collect();
    assert_eq!(freqs, vec![1000, 675, 424]);
}

#[test]
fn tsv_loader_merge_and_recognition_tail_edge_cases() {
    use akshar_core::dictionary::{
        encode_akd, parse_bigrams_tsv, parse_dictionary_tsv, with_recognition_tail, AkdLexicon,
        CoreLexicon, DictionaryRow, LexiconAliasTable,
    };
    use akshar_core::traits::NepaliLexiconStore;

    // Duplicate collapsing, BOM, CRLF, and nukta decomposition.
    let rows = parse_dictionary_tsv(
        "\u{FEFF}# header\r\nनेपाल\t300\t0\r\nनेपाल\t700\t1\r\n  कमल  \t20\n\u{095C}\t10\n",
        100,
        None,
    );
    assert_eq!(rows.len(), 3);
    assert_eq!(
        rows[0],
        DictionaryRow {
            word: String::from("नेपाल"),
            frequency: 700,
            flags: 1
        }
    );
    assert_eq!(
        rows[1],
        DictionaryRow {
            word: String::from("कमल"),
            frequency: 20,
            flags: 0
        }
    );
    assert_eq!(rows[2].word, "\u{0921}\u{093C}");

    // Raw corpus counts rescaled keeping order.
    let scaled = parse_dictionary_tsv("क\t1000000\nख\t5000\nग\t1\n", 100, None);
    assert_eq!(scaled[0].frequency, 1000);
    assert!((2..=999).contains(&scaled[1].frequency));
    assert!((1..=scaled[1].frequency).contains(&scaled[2].frequency));

    // Bigrams TSV parsing.
    let bigrams = parse_bigrams_tsv("# bigrams\nमेरो\tनाम\t90\nतिम्रो घर\n");
    assert_eq!(bigrams.len(), 2);
    assert_eq!(bigrams[0].weight, 90);
    assert_eq!(bigrams[1].weight, 50);

    // CoreLexicon::merge_rows keeps higher freq unless override_frequencies = true.
    let base = CoreLexicon::starter();
    let merge_in = parse_dictionary_tsv(
        "नमस्ते\t5\t0\nसितौला\t300\t0\nगालीशब्द\t10\t1\nhello\t900\t0\n",
        100,
        None,
    );
    let merged = base.merge_rows(&merge_in, false);
    assert_eq!(merged.word_count(), base.word_count() + 2);
    assert_eq!(merged.frequency_of("नमस्ते"), base.frequency_of("नमस्ते"));
    assert_eq!(merged.frequency_of("सितौला"), 300);
    assert!(!merged.contains("hello"));

    let overridden = base.merge_rows(&merge_in, true);
    assert_eq!(overridden.frequency_of("नमस्ते"), 5);

    // Recognition tail root policy (`may_be_root`) matches RecognitionTailTest.
    let akd_rows = vec![
        DictionaryRow {
            word: String::from("किमालूड"),
            frequency: 500,
            flags: with_tier(0, LexiconTier::Common),
        },
        DictionaryRow {
            word: String::from("फडमालीक"),
            frequency: 450,
            flags: with_tier(0, LexiconTier::Common),
        },
    ];
    let base_akd = encode_akd(&akd_rows, &[], "unit-tail", 16).expect("encode akd");
    let with_tail =
        with_recognition_tail(&base_akd, &["गोसानेप", "गोसानेपट", "फडमालीक"]).expect("with tail");
    let akd = AkdLexicon::from_bytes(Bytes::from_vec(with_tail), true).expect("parse tail");
    assert_eq!(akd.word_count(), 2);
    assert_eq!(akd.recognition_tail_count(), 2);
    assert!(akd.in_recognition_tail("गोसानेप"));
    assert!(!akd.in_recognition_tail("फडमालीक"));
    assert!(!akd.has_record("गोसानेप"));
    assert!(akd.contains("गोसानेप"));

    let lex = CoreLexicon::new(
        Vec::new(),
        Vec::new(),
        Vec::new(),
        Some(akd),
        EligibilityConfig::default(),
        LexiconAliasTable::empty(),
    );
    let tail_flags = lex.flags_of("गोसानेप").expect("tail flags");
    assert!(lex.is_recognition_only("गोसानेप"));
    assert!(!lex.may_be_root("गोसानेप", tail_flags));
    assert!(lex.may_be_root("किमालूड", lex.flags_of("किमालूड").unwrap()));

    let lex_roots = lex.with_eligibility(EligibilityConfig {
        recognition_tail_roots: true,
        ..EligibilityConfig::default()
    });
    assert!(lex_roots.may_be_root("गोसानेप", tail_flags));
}

#[test]
fn typing_language_model_fill_next_words_and_evidence_rules() {
    use akshar_core::dictionary::{CoreLexicon, ModelNextWordRule};
    use akshar_core::traits::{
        LanguageModelStore, MorphologyAnalyzer, NepaliLexiconStore, OverlayView,
    };
    use akshar_core::types::{Candidate, CandidateKind, LmPrediction, WordRecognition};

    struct PairModel {
        vocab: Vec<&'static str>,
        pairs: HashMap<(&'static str, &'static str), f32>,
        single: HashMap<&'static str, f32>,
    }

    impl LanguageModelStore for PairModel {
        fn order(&self) -> u8 {
            2
        }
        fn vocabulary_size(&self) -> usize {
            self.vocab.len()
        }
        fn start_state(&self) -> u64 {
            0
        }
        fn size_bytes(&self) -> usize {
            0
        }
        fn word_id(&self, word: &str) -> u32 {
            self.vocab.iter().position(|&w| w == word).unwrap_or(0) as u32
        }
        fn word_of(&self, id: u32) -> Option<String> {
            if id == 0 {
                None
            } else {
                self.vocab.get(id as usize).map(|&s| s.to_owned())
            }
        }
        fn next_state(&self, _state: u64, word_id: u32) -> u64 {
            let w = self.vocab[word_id as usize];
            if self.pairs.keys().any(|&(a, _)| a == w) {
                u64::from(word_id)
            } else {
                0
            }
        }
        fn log_prob(&self, state: u64, word_id: u32) -> f32 {
            let w = self.vocab[word_id as usize];
            let alone = self.single.get(w).copied().unwrap_or(-12.0);
            if state == 0 {
                return alone;
            }
            let prev = self.vocab[state as usize];
            self.pairs.get(&(prev, w)).copied().unwrap_or(alone - 1.0)
        }
        fn log_prob_end(&self, state: u64) -> f32 {
            self.log_prob(state, 0)
        }
        fn unknown_word_log_prob(&self, state: u64, _word: &str) -> f32 {
            self.log_prob(state, 0)
        }
        fn predict(&self, state: u64, limit: usize) -> Vec<LmPrediction> {
            let mut v: Vec<LmPrediction> = (1..self.vocab.len())
                .map(|id| LmPrediction {
                    word_id: id as u32,
                    word: self.vocab[id].to_owned(),
                    log_prob: self.log_prob(state, id as u32),
                })
                .collect();
            v.sort_by(|a, b| b.log_prob.total_cmp(&a.log_prob));
            v.truncate(limit);
            v
        }
    }

    struct SimpleMorph;
    impl MorphologyAnalyzer for SimpleMorph {
        fn recognise(
            &self,
            word: &str,
            lexicon: &dyn NepaliLexiconStore,
            _overlay: Option<&dyn OverlayView>,
            _weak_roots: bool,
            _analyse_listed: bool,
        ) -> WordRecognition {
            match lexicon.entry(word) {
                Some(e) => WordRecognition {
                    word: Arc::from(word),
                    is_listed: true,
                    is_form: false,
                    is_personal: false,
                    is_weak_form: false,
                    flags: e.flags,
                    weight: e.frequency,
                    root: None,
                    spelling: None,
                    analysis_spelling: None,
                    weak_spelling: None,
                },
                None => WordRecognition {
                    word: Arc::from(word),
                    is_listed: false,
                    is_form: false,
                    is_personal: false,
                    is_weak_form: false,
                    flags: 0,
                    weight: 0,
                    root: None,
                    spelling: None,
                    analysis_spelling: None,
                    weak_spelling: None,
                },
            }
        }
        fn decompose_romanized_inflection(
            &self,
            _lower: &str,
            _enhanced: bool,
            _lexicon: &dyn NepaliLexiconStore,
            _overlay: Option<&dyn OverlayView>,
            _curated_stems: Option<akshar_core::traits::CuratedStemsFn<'_>>,
        ) -> Vec<(String, f64)> {
            Vec::new()
        }
        fn decompose_devanagari(
            &self,
            _word: &str,
            _lexicon: &dyn NepaliLexiconStore,
        ) -> Option<(String, String)> {
            None
        }
        fn clear_session_cache(&self) {}
        fn session_cache_len(&self) -> usize {
            0
        }
    }

    let lex = CoreLexicon::starter().merge_rows(
        &[akshar_core::dictionary::DictionaryRow {
            word: String::from("गालीशब्द"),
            frequency: 300,
            flags: FLAG_POSSIBLY_OFFENSIVE,
        }],
        false,
    );
    let followers = ["गालीशब्द", "टटठठडड", "घर", "पानी", "किताब", "राम्रो"];
    let mut pairs = HashMap::new();
    for (i, &w) in followers.iter().enumerate() {
        pairs.insert(("झिलिमिली", w), -1.0 - i as f32);
    }
    let mut vocab = vec!["<unk>", "झिलिमिली"];
    vocab.extend_from_slice(&followers);
    let model = PairModel {
        vocab,
        pairs,
        single: HashMap::from([("घर", -6.0), ("पानी", -6.0)]),
    };

    let typing = TypingLanguageModel::new(&model, TypingLanguageModelConfig::default());
    let offered = vec![Candidate {
        text: String::from("नेपाल"),
        secondary_text: None,
        raw_typed_text: None,
        confidence: 0.9,
        kind: CandidateKind::Word,
        is_auto_commit: false,
        is_verbatim: false,
        is_eligible_for_user_removal: true,
    }];
    let filled = typing.fill_next_words(
        &offered,
        4,
        "झिलिमिली",
        None,
        &lex,
        &SimpleMorph,
        None,
        false,
    );
    assert_eq!(filled.len(), 4);
    assert_eq!(filled[0].text, "नेपाल");
    assert!(!filled.iter().any(|c| c.text == "गालीशब्द"));
    assert!(!filled.iter().any(|c| c.text == "टटठठडड"));
    assert_eq!(filled[1].text, "घर");
    assert!(filled[1].confidence <= filled[0].confidence);

    // Allow offensive surfaces the offensive follower.
    let filled_off = typing.fill_next_words(
        &offered,
        4,
        "झिलिमिली",
        None,
        &lex,
        &SimpleMorph,
        None,
        true,
    );
    assert!(filled_off.iter().any(|c| c.text == "गालीशब्द"));

    // AnyModelWord surfaces unlisted word while still blocking offensive.
    let typing_any = TypingLanguageModel::new(
        &model,
        TypingLanguageModelConfig {
            next_word_rule: ModelNextWordRule::AnyModelWord,
            ..TypingLanguageModelConfig::default()
        },
    );
    let filled_any = typing_any.fill_next_words(
        &offered,
        4,
        "झिलिमिली",
        None,
        &lex,
        &SimpleMorph,
        None,
        false,
    );
    assert!(filled_any.iter().any(|c| c.text == "टटठठडड"));
    assert!(!filled_any.iter().any(|c| c.text == "गालीशब्द"));

    // Unseen context fills nothing under default config.
    let filled_unseen =
        typing.fill_next_words(&offered, 4, "पानी", None, &lex, &SimpleMorph, None, false);
    assert_eq!(filled_unseen.len(), 1);
}
