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

//! Seeded robustness, edge-case, cancellation, and no-panic tests for `akshar-core::translit`.

use std::collections::HashMap;

use akshar_core::dictionary::StubNepaliLexicon;
use akshar_core::error::CoreError;
use akshar_core::intelligence::StubMorphologyAnalyzer;
use akshar_core::traits::{TranslitContext, TransliteratorEngine, UnicodeProcessor};
use akshar_core::translit::composer::{
    preeti_accessible_key_description, preeti_type_key_outputs, preeti_type_sequence,
};
use akshar_core::translit::input_guard::previous_two_words;
use akshar_core::translit::lattice;
use akshar_core::translit::nikit::{
    chat_alt_roman, devanagari_skeleton, normalize_elongation, orthographic_key,
};
use akshar_core::translit::numbers::{self, DigitSystem, NumberOptions};
use akshar_core::translit::phonetics::{
    levenshtein, loose_key, loose_keys, phonetic_fidelity, romanize, similarity, skeleton,
    PhoneticScratch,
};
use akshar_core::translit::transliterator::{
    tokenize_sentence, transliterate_sentence, RomanizedTransliterator,
};
use akshar_core::translit::unicode::{
    drop_virama_after_matra, has_virama_after_matra, normalize_text, normalize_word,
    to_ascii_digits, to_nepali_digits,
};
use akshar_core::translit::DevanagariUnicodeProcessor;
use akshar_core::types::{CancelToken, TransliterationMode};

struct XorShift64(u64);

impl XorShift64 {
    fn next_u64(&mut self) -> u64 {
        let mut x = self.0;
        x ^= x << 13;
        x ^= x >> 7;
        x ^= x << 17;
        self.0 = x;
        x
    }

    fn range(&mut self, bound: usize) -> usize {
        (self.next_u64() as usize) % bound
    }
}

fn random_adversarial_string(rng: &mut XorShift64, max_len: usize) -> String {
    const POOL: &[char] = &[
        '\0', '\t', '\n', '\r', ' ', 'a', 'z', 'A', 'Z', '0', '9', '-', '.', '/', ':', ',', '%',
        '$', '+', '!', '?', '@', '#', '_', '\u{00A0}', '\u{0900}', '\u{0901}', '\u{0902}',
        '\u{0903}', '\u{0905}', '\u{0907}', '\u{0915}', '\u{091B}', '\u{0928}', '\u{092A}',
        '\u{092D}', '\u{092F}', '\u{0930}', '\u{0931}', '\u{0933}', '\u{093C}', '\u{093E}',
        '\u{093F}', '\u{0940}', '\u{0947}', '\u{0948}', '\u{094B}', '\u{094D}', '\u{0951}',
        '\u{0958}', '\u{0964}', '\u{0965}', '\u{0966}', '\u{096F}', '\u{200C}', '\u{200D}',
        '\u{20AC}', '\u{2212}', '\u{3000}', '\u{A8E0}', '\u{E000}', '😀', '🇳', '🇵',
    ];
    let len = rng.range(max_len + 1);
    let mut s = String::with_capacity(len * 3);
    for _ in 0..len {
        s.push(POOL[rng.range(POOL.len())]);
    }
    s
}

#[test]
fn seeded_adversarial_unicode_composer_deletion_never_panic() {
    let proc = DevanagariUnicodeProcessor;
    let mut rng = XorShift64(0xDEAD_BEEF_CAFE_2027);
    for _ in 0..2_000 {
        let a = random_adversarial_string(&mut rng, 40);
        let b = random_adversarial_string(&mut rng, 12);

        let n1 = proc.normalize_devanagari(&a);
        let n2 = proc.normalize_devanagari(&n1);
        assert_eq!(n1, n2, "normalize_devanagari must be idempotent");

        let _ = proc.to_preferred_eyelash_ra(&a);
        let nw1 = normalize_word(&a);
        let nw2 = normalize_word(&nw1);
        // Note: on precomposed nukta exclusion U+0958..U+095F followed by U+093C, Kotlin's
        // DevanagariTextNormalizer takes 2 passes to stabilize (reproduced verbatim for parity).
        assert_eq!(nw2, normalize_word(&nw2), "normalize_word must stabilize");
        let _ = drop_virama_after_matra(&a);
        let _ = has_virama_after_matra(&a);
        let _ = normalize_text(&a);
        let _ = to_ascii_digits(&to_nepali_digits(&a));

        for ikar in [false, true] {
            for full in [false, true] {
                let act = proc.compose(&a, &b, ikar, full).unwrap();
                assert!(
                    (act.delete_utf16_before_cursor as usize) <= a.encode_utf16().count(),
                    "delete count must never exceed preceding UTF-16 length"
                );
            }
        }
        let _ = preeti_type_sequence(&b);
        let _ = preeti_type_key_outputs(&[a.as_str(), b.as_str()]);
        let _ = preeti_accessible_key_description(&b);

        let del = proc.chars_to_delete_before_cursor(&a).unwrap();
        if let Some(u) = del.delete_utf16_before_cursor {
            assert!((u as usize) <= a.encode_utf16().count());
        }
        let utf16_len = a.encode_utf16().count() as u32;
        for cursor in [
            0,
            1,
            utf16_len / 2,
            utf16_len,
            utf16_len.saturating_add(50),
            u32::MAX,
        ] {
            let p = proc.previous_akshara_boundary(&a, cursor).unwrap();
            let n = proc.next_akshara_boundary(&a, cursor).unwrap();
            assert!(p <= utf16_len);
            assert!(n <= utf16_len);
            assert!(p <= cursor.min(utf16_len));
            assert!(n >= cursor.min(utf16_len));
        }
    }
}

#[test]
fn seeded_adversarial_phonetics_lattice_numbers_translit_never_panic() {
    let mut rng = XorShift64(0x1234_5678_9ABC_DEF0);
    let mut scratch = PhoneticScratch::with_capacity(64);
    let tr = RomanizedTransliterator::default();
    let lex = StubNepaliLexicon::default();
    let morph = StubMorphologyAnalyzer;

    for _ in 0..1_000 {
        let a = random_adversarial_string(&mut rng, 48);
        let b = random_adversarial_string(&mut rng, 24);

        let _ = romanize(&a);
        let lk = loose_key(&a);
        let _ = loose_keys(&a);
        let _ = skeleton(&lk);
        let _ = levenshtein(&a, &b);
        let sim = similarity(&a, &b);
        assert!((0.0..=1.0).contains(&sim));
        let fid = phonetic_fidelity(&a, &b, None, true, None, None, None, &mut scratch);
        assert!((0.0..=1.0).contains(&fid));

        let _ = lattice::generate(&b, 8, true);
        let _ = lattice::generate(&b, 0, false);

        let _ = normalize_elongation(&a);
        let _ = chat_alt_roman(&a);
        let _ = orthographic_key(&a);
        let _ = devanagari_skeleton(&a);
        let _ = previous_two_words(&a, &b);

        let _ = numbers::devanagari_digits(&a);
        let _ = numbers::digit_form(&a, DigitSystem::Devanagari);
        let _ = numbers::is_protected(&a);
        let _ = numbers::is_follower(&a);
        let _ = numbers::followers(&a, 8);
        let _ = numbers::digit_letter_breaks(&a);
        let _ = numbers::parse_expression(&a);
        let _ = numbers::normalize(&a, NumberOptions::DEFAULT);
        let _ = numbers::normalize(&a, NumberOptions::ALWAYS_DIGITS);

        let _ = tokenize_sentence(&a);
        let ctx = TranslitContext {
            romanized_word: &b,
            previous_word: Some(&a),
            previous_previous_word: None,
            max_candidates: 5,
            allow_possibly_offensive: false,
            mode: TransliterationMode::BilingualMixed,
            lexicon: &lex,
            english: None,
            morphology: &morph,
            language_model: None,
            overlay: None,
        };
        let res = tr.transliterate(&ctx, None).unwrap();
        assert!(res.len() <= 5);
    }
}

#[test]
fn extreme_lengths_and_numeric_overflows_handled_cleanly() {
    let huge_latin = "namaste".repeat(500);
    let huge_deva = "नमस्ते".repeat(500);
    let proc = DevanagariUnicodeProcessor;
    assert_eq!(proc.normalize_devanagari(&huge_deva), huge_deva);
    let _ = lattice::generate(&huge_latin[..120], 8, true);
    assert!(numbers::parse_expression(&"9".repeat(50)).is_none());
    assert!(numbers::parse_expression("0/0").is_none());
    assert!(numbers::parse_expression("1/0").is_none());
    assert!(numbers::parse_expression("२०८१ साल बैशाख ३३ गते").is_none());
    assert!(numbers::parse_expression("सन् २०२३ फेब्रुअरी २९ तारिख").is_none());
    assert!(numbers::parse_expression("एक सय सय हजार हजार").is_none());
    let _ = numbers::normalize(&"पाँच सय ".repeat(200), NumberOptions::DEFAULT);
    assert_eq!(
        tokenize_sentence(&huge_latin)
            .iter()
            .map(|(s, _)| s.len())
            .sum::<usize>(),
        huge_latin.len()
    );
}

#[test]
fn cancel_token_aborts_transliterate_and_sentence() {
    let token = CancelToken::new();
    let g1 = token.cancel_and_bump();
    let _g2 = token.cancel_and_bump();
    let check = token.check_for(g1);

    let tr = RomanizedTransliterator::default();
    let lex = StubNepaliLexicon::default();
    let morph = StubMorphologyAnalyzer;
    let ctx = TranslitContext {
        romanized_word: "namaste",
        previous_word: None,
        previous_previous_word: None,
        max_candidates: 5,
        allow_possibly_offensive: false,
        mode: TransliterationMode::BilingualMixed,
        lexicon: &lex,
        english: None,
        morphology: &morph,
        language_model: None,
        overlay: None,
    };
    assert_eq!(
        tr.transliterate(&ctx, Some(check)),
        Err(CoreError::Cancelled)
    );
    assert_eq!(
        transliterate_sentence(
            &tr,
            "namaste nepal",
            &HashMap::new(),
            5,
            false,
            TransliterationMode::BilingualMixed,
            &lex,
            None,
            &morph,
            None,
            None,
            Some(check),
        ),
        Err(CoreError::Cancelled)
    );
}
