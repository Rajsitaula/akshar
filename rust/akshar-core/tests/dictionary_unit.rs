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
