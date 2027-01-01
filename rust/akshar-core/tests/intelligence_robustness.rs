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

//! Seeded randomized and malformed-input robustness tests for Part 4 (`intelligence`).

use std::collections::HashMap;
use std::path::PathBuf;

use akshar_core::dictionary::load_nepali_lexicon;
use akshar_core::intelligence::{
    GeneratorOptions, LemmaClass, NepaliAutocorrectEngine, NepaliFormGenerator, NepaliMorphology,
    NepaliMorphologyEngine, NepaliVerbForms, NepaliWordForms, NepaliWordPredictor,
    PersonalizationNormalizer, PreviousWordKind, PreviousWordKinds, RomanContextClassTable,
    RomanContextConfig, RomanContextRule, SensitiveTokenFilter, UserLexiconOverlay,
};
use akshar_core::traits::{
    AutocorrectEngineTrait, IntelligenceContext, NepaliLexiconStore, OverlayView,
    WordPredictorTrait,
};
use akshar_core::types::{Bytes, EligibilityConfig};

struct Rng(u64);

impl Rng {
    fn new(seed: u64) -> Self {
        Self(seed)
    }

    fn next_u64(&mut self) -> u64 {
        let mut x = self.0;
        x ^= x << 13;
        x ^= x >> 7;
        x ^= x << 17;
        self.0 = x;
        x
    }

    fn usize(&mut self, bound: usize) -> usize {
        (self.next_u64() as usize) % bound.max(1)
    }

    fn byte(&mut self) -> u8 {
        self.next_u64() as u8
    }
}

fn starter_lexicon() -> Box<dyn NepaliLexiconStore> {
    let root = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .parent()
        .unwrap()
        .parent()
        .unwrap()
        .to_path_buf();
    let dict = root.join("app/src/main/assets/ime/dict/ne_NP");
    let akd = std::fs::read(dict.join("akshar_ne_v1.akd"))
        .ok()
        .map(Bytes::from_vec);
    load_nepali_lexicon(akd, None, None, EligibilityConfig::default()).expect("load lexicon")
}

#[test]
fn akcc_damaged_truncated_and_random_blobs_never_panic() {
    let mut rows: HashMap<String, [f64; PreviousWordKind::COUNT]> = HashMap::new();
    rows.insert("घर".to_owned(), [0.5; PreviousWordKind::COUNT]);
    rows.insert("नेपाल".to_owned(), [-1.25; PreviousWordKind::COUNT]);
    let valid = RomanContextClassTable::write(&rows, None);
    assert!(RomanContextClassTable::load(&valid).is_ok());

    // Every truncation must fail cleanly.
    for cut in 0..valid.len() {
        assert!(
            RomanContextClassTable::load(&valid[..cut]).is_err(),
            "truncation at {cut} unexpectedly succeeded"
        );
    }

    // Trailing byte must fail cleanly.
    let mut extended = valid.clone();
    extended.push(0);
    assert!(RomanContextClassTable::load(&extended).is_err());

    // Single-bit flip at every byte offset must fail cleanly (CRC or header check).
    for i in 0..valid.len() {
        let mut damaged = valid.clone();
        damaged[i] ^= 0x01;
        assert!(
            RomanContextClassTable::load(&damaged).is_err(),
            "bit flip at offset {i} unexpectedly succeeded"
        );
    }

    // Extreme header counts (no OOM / overflow on 32-bit or 64-bit).
    for bad_count in [u32::MAX, i32::MAX as u32, 0x8000_0000, 1_000_000] {
        let mut hdr = valid.clone();
        hdr[8..12].copy_from_slice(&bad_count.to_le_bytes());
        assert!(RomanContextClassTable::load(&hdr).is_err());
    }

    // 2,000 seeded random byte slices of varying lengths.
    let mut rng = Rng::new(0x414B_4343_524F_4255);
    for _ in 0..2_000 {
        let len = rng.usize(128);
        let mut buf = vec![0u8; len];
        for b in &mut buf {
            *b = rng.byte();
        }
        if len >= 4 && rng.usize(4) == 0 {
            buf[0..4].copy_from_slice(b"AKCC");
        }
        let _ = RomanContextClassTable::load(&buf);
    }
}

#[test]
fn overlay_malformed_and_random_tsvs_never_panic() {
    let mut rng = Rng::new(0x4F56_5453_5652_4F42);
    let nasty_inputs = [
        "",
        "\0\0\0\t\0\n\r\n",
        "# header only\n",
        "WORD\t\t\t\t\t\t\t\n",
        "WORD\tघर\t999999999999999999999999\t-999999999999\ttrue\tne-NP\n",
        "STAGED\tनेपाल\t-5\tNaN\t99999999999999999999\n",
        "ROMAN_PREF\tk\tके\t999999999\t-999999999\t-1\ttrue\n",
        "BIGRAM\tमेरो\tघर\t999999999999\n",
        "USAGE\tघर\t999999999999\t999999999999\n",
        "SHORTCUT\t\t\nSHORTCUT\ta\tb\tc\td\n",
        "BLOCKED\t\nREJECTION\ta\tb\t999999999999\n",
        &format!("WORD\t{}\t500\t1\ttrue\tne-NP\n", "अ".repeat(50_000)),
        &"\t".repeat(20_000),
        &"\n".repeat(20_000),
    ];

    for tsv in nasty_inputs {
        let ov = UserLexiconOverlay::new();
        let _ = ov.import_learned_state_tsv(tsv);
        let _ = ov.import_from_tsv(tsv, false);
        let _ = ov.import_from_tsv(tsv, true);
        let _ = ov.export_learned_state_tsv(true);
        let _ = ov.export_to_tsv();
    }

    let tokens = [
        "WORD",
        "STAGED",
        "ROMAN_PREF",
        "BIGRAM",
        "USAGE",
        "SHORTCUT",
        "BLOCKED",
        "REJECTION",
        "घर",
        "नेपाल",
        "गर्\u{200D}यो",
        "\t",
        "\n",
        "\r",
        "-1",
        "0",
        "99999999999",
        "true",
        "false",
        "NaN",
        "k",
        "ne-NP",
        "en-US",
        "🦀",
        "\u{200D}",
        "\u{094D}",
    ];
    let ov = UserLexiconOverlay::new();
    for _ in 0..300 {
        let mut s = String::new();
        let parts = rng.usize(40) + 1;
        for _ in 0..parts {
            s.push_str(tokens[rng.usize(tokens.len())]);
            if rng.usize(3) == 0 {
                s.push('\t');
            }
            if rng.usize(6) == 0 {
                s.push('\n');
            }
        }
        let _ = ov.import_learned_state_tsv(&s);
        let _ = ov.import_from_tsv(&s, false);
    }
    let _ = ov.apply_decay(50_000);
    let _ = ov.evict_learned_over_cap(50_000, 10, 10, 10);
}

#[test]
fn extreme_and_random_unicode_strings_never_panic_any_intelligence_api() {
    let lex = starter_lexicon();
    let lex_ref: &dyn NepaliLexiconStore = lex.as_ref();
    let morph = NepaliMorphology::new();
    let ac = NepaliAutocorrectEngine::new();
    let pred = NepaliWordPredictor::new();
    let ov = UserLexiconOverlay::new();
    ov.add_word("अक्षरकीबोर्ड", 600, Some("ne-NP"));
    let snap = ov.snapshot();
    let ov_view: &dyn OverlayView = snap.as_ref();

    let ctx = IntelligenceContext {
        lexicon: lex_ref,
        language_model: None,
        morphology: &morph,
        overlay: Some(ov_view),
        allow_possibly_offensive: false,
    };

    let mut rows: HashMap<String, [f64; PreviousWordKind::COUNT]> = HashMap::new();
    rows.insert("घर".to_owned(), [1.0; PreviousWordKind::COUNT]);
    let tbl_bytes = RomanContextClassTable::write(&rows, None);
    let tbl = RomanContextClassTable::load(&tbl_bytes).unwrap();
    let rule = RomanContextRule::new(Some(tbl), RomanContextConfig::default(), None);

    let mut cases: Vec<String> = vec![
        String::new(),
        " ".to_owned(),
        "\0\t\n\r\u{0085}\u{00A0}\u{200B}\u{200C}\u{200D}\u{FEFF}".to_owned(),
        "\u{094D}".repeat(300),
        "\u{200D}".repeat(300),
        "क\u{094D}".repeat(200),
        "अ".repeat(2_000),
        "a".repeat(2_000),
        "र\u{094D}\u{200D}य".repeat(100),
        "ऱ\u{094D}".repeat(100),
        "नमस्ते\u{1F600}\u{10FFFF}\u{FFFF}hello१२३".to_owned(),
        "घरहरूकोमाबाटलेलाईसँग".to_owned(),
        "गर्नुहोलाछैनथिएनन्".to_owned(),
    ];

    let chars: Vec<char> =
        "अआइईउकखगघङचछजझटठडढतथदधनपफबभमयरऱलवशषसह्ािीुूेैोौंँः़०१२३९abcXYZ019@#-_ \t\u{200C}\u{200D}🦀"
            .chars()
            .collect();
    let mut rng = Rng::new(0x494E_5445_4C4C_524F);
    for _ in 0..400 {
        let len = rng.usize(48);
        let mut s = String::new();
        for _ in 0..len {
            s.push(chars[rng.usize(chars.len())]);
        }
        cases.push(s);
    }

    let lemma_classes = [
        LemmaClass::Verb,
        LemmaClass::VerbKeepsVowel,
        LemmaClass::Noun,
        LemmaClass::ProperNoun,
        LemmaClass::Adjective,
        LemmaClass::Pronoun,
        LemmaClass::Numeral,
        LemmaClass::Indeclinable,
    ];

    for (i, s) in cases.iter().enumerate() {
        let _ = PersonalizationNormalizer::normalize_display(s);
        let _ = PersonalizationNormalizer::lookup_key(s);
        let _ = PersonalizationNormalizer::roman_input_key(s);
        let _ = PersonalizationNormalizer::strip_orphan_joiners(s);
        let _ = SensitiveTokenFilter::is_learnable(s);

        let _ = morph.recognise_rich(s, lex_ref, Some(ov_view), true, true);
        let _ = NepaliMorphology::standard_form(s, lex_ref, Some(ov_view));
        let _ = NepaliMorphology::guess_root(s, lex_ref, true);
        let _ = NepaliMorphology::class_of(s, lex_ref);
        if s.len() < 120 {
            let _ = NepaliMorphology::generate(s, lex_ref, 1);
            let mut opts = GeneratorOptions::default();
            let _ = NepaliFormGenerator::forms(
                s,
                lemma_classes[i % lemma_classes.len()],
                &mut opts,
                &mut |_, _| {},
            );
        }

        let _ = NepaliVerbForms::analyze(s, lex_ref);
        let _ = NepaliVerbForms::is_finite(s, lex_ref);
        let _ = NepaliVerbForms::infinitive_of_stem(s, lex_ref);
        let _ = NepaliWordForms::describe(s, lex_ref, &morph, Some(ov_view));
        let _ = NepaliWordForms::is_known(s, lex_ref, &morph, Some(ov_view));
        let _ = NepaliWordForms::is_core_word(s, lex_ref, &morph, Some(ov_view));
        let _ = NepaliWordForms::is_number(s);
        let _ = NepaliWordForms::base_letters(s);
        let _ = NepaliWordForms::is_devanagari_word(s);

        let _ = NepaliMorphologyEngine::is_valid_inflected_devanagari(
            s,
            lex_ref,
            &morph,
            Some(ov_view),
        );
        let _ = NepaliMorphologyEngine::decompose_devanagari(s, lex_ref);
        let _ = NepaliMorphologyEngine::decompose_romanized_inflection(s, lex_ref, Some(ov_view));
        let _ = NepaliMorphologyEngine::decompose_enhanced_romanized_inflection(
            s,
            lex_ref,
            Some(ov_view),
            None,
        );

        let _ = ac.edit_cost(s, "नमस्ते", 2.0);
        let _ = ac.is_valid_word(s, lex_ref, &morph, Some(ov_view));
        let _ = ac.standard_spelling(s, lex_ref, &morph, Some(ov_view));
        let _ = ac.spelling_confidence(s, lex_ref, &morph, Some(ov_view));
        if i < 60 {
            let _ = ac.corrections(s, 5, &ctx, None);
            let _ = ac.suggest_detailed(s, Some("मेरो"), None, 5, true, 0.72, false, &ctx, None);
        }
        let _ = pred.predict_completions(s, Some("मेरो"), None, 5, &ctx, None);
        let _ = pred.predict_next_words(s, None, 5, &ctx, None);

        let _ = PreviousWordKinds::of(s, lex_ref, &morph);
        let _ = PreviousWordKinds::is_number(s);
        let _ = PreviousWordKinds::context_token(s);
        let _ = rule.shift_of(s, "मेरो", lex_ref, &morph);
        let mut sc = vec![(s.clone(), 1.0), ("घर".to_owned(), 0.5)];
        rule.apply(&mut sc, Some(s), lex_ref, &morph);
    }
}
