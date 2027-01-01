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

//! Opt-in release benchmark harness matching `IntelligenceParityDump.benchmarkIntelligenceIfEnabled`.
//!
//! Run with:
//! `AKSHAR_BENCH_INTELLIGENCE=1 akshar-heavy cargo test --release -p akshar-core --test intelligence_bench -- --nocapture`

use std::hint::black_box;
use std::path::PathBuf;
use std::time::Instant;

use akshar_core::dictionary::{load_language_model, load_nepali_lexicon};
use akshar_core::intelligence::{
    NepaliAutocorrectEngine, NepaliMorphology, NepaliMorphologyEngine, NepaliVerbForms,
    NepaliWordPredictor, SensitiveTokenFilter, UserLexiconOverlay,
};
use akshar_core::traits::{
    AutocorrectEngineTrait, IntelligenceContext, LanguageModelStore, NepaliLexiconStore,
    OverlayView, WordPredictorTrait,
};
use akshar_core::types::{Bytes, EligibilityConfig};

fn kotlin_default_eligibility() -> EligibilityConfig {
    EligibilityConfig {
        tiers_enabled: true,
        transliteration_margin: 0.75,
        transliteration_lattice_margin: 0.45,
        transliteration_completion_margin: 0.40,
        transliteration_short_form_margin: 1.0,
        completion_margin: 0.55,
        correction_margin: 0.35,
        voice_penalized_bonus: 0.5,
        weak_typed_word_max_frequency: 50,
        weak_form_max_weight: 0,
        recognition_tail_roots: false,
    }
}

fn build_shared_overlay() -> UserLexiconOverlay {
    let ov = UserLexiconOverlay::new();
    ov.add_word("अक्षरकीबोर्ड", 600, Some("ne-NP"));
    ov.add_word("मेस्सीपुर", 450, Some("ne-NP"));
    ov.add_word("गर्\u{200D}यो", 500, Some("ne-NP"));
    ov.add_word("अन्जुला", 300, Some("ne-NP"));
    ov.add_word("कोठावारी", 420, Some("ne-NP"));
    ov.add_learned_word("काठमाण्डू", 350, Some("ne-NP"), 3, 20000, false);
    ov.add_shortcut("धन्य", "धन्यवाद हजुर");
    ov.add_shortcut("नम", "नमस्कार");
    ov.add_shortcut("addr", "काठमाडौँ, नेपाल");
    ov.block_word("बकवास");
    ov.block_word("असफल");
    ov.record_committed_bigram("मेरो", "अक्षरकीबोर्ड", false);
    ov.record_committed_bigram("मेरो", "अक्षरकीबोर्ड", false);
    ov.record_committed_bigram("आज", "बैठक", false);
    ov.record_committed_bigram("तपाईं", "नमस्ते", false);
    ov.record_committed_word("अक्षरकीबोर्ड", false);
    ov.record_committed_word("नेपाल", false);
    ov.record_committed_word("नेपाल", false);
    ov.record_rejection("नमते", "नमस्ते", false);
    ov.record_rejection("नमते", "नमस्ते", false);
    ov.record_romanized_preference("k", "के", false, 20000, false);
    ov.record_romanized_preference("k", "के", false, 20000, false);
    ov.record_romanized_preference("ghar", "घर", false, 20000, false);
    ov
}

fn measure_us(warmup: usize, iters: usize, mut f: impl FnMut()) -> f64 {
    for _ in 0..warmup {
        f();
    }
    let start = Instant::now();
    for _ in 0..iters {
        f();
    }
    let elapsed_ns = start.elapsed().as_nanos() as f64;
    (elapsed_ns / iters as f64) / 1000.0
}

#[test]
fn benchmark_intelligence_hot_paths() {
    if std::env::var("AKSHAR_BENCH_INTELLIGENCE").as_deref() != Ok("1") {
        println!("Skipping intelligence_bench: set AKSHAR_BENCH_INTELLIGENCE=1 to run");
        return;
    }

    let root = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .parent()
        .unwrap()
        .parent()
        .unwrap()
        .to_path_buf();
    let dict = root.join("app/src/main/assets/ime/dict/ne_NP");
    let akd = std::fs::read(dict.join("akshar_ne_v1.akd")).expect("read akd");
    let aliases =
        std::fs::read_to_string(dict.join("akshar_ne_aliases_v1.tsv")).expect("read aliases");
    let roman = std::fs::read_to_string(dict.join("akshar_ne_roman_v1.tsv")).expect("read roman");
    let lex = load_nepali_lexicon(
        Some(Bytes::from_vec(akd)),
        Some(&aliases),
        Some(&roman),
        kotlin_default_eligibility(),
    )
    .expect("load lexicon");
    let lm_bytes = std::fs::read(
        root.join("app/src/main/assets/ime/lm/ne_NP/open-sa/ne-open-sa-3g-p1e-6g.aklm"),
    )
    .expect("read aklm");
    let lm = load_language_model(&[Bytes::from_vec(lm_bytes)]).expect("load lm");

    let lex_ref: &dyn NepaliLexiconStore = lex.as_ref();
    let lm_ref: &dyn LanguageModelStore = lm.as_ref();
    let morph = NepaliMorphology::new();
    let ac = NepaliAutocorrectEngine::new();
    let pred = NepaliWordPredictor::new();
    let ov = build_shared_overlay();
    let snap = ov.snapshot();
    let ov_view: &dyn OverlayView = snap.as_ref();

    let ctx_ov = IntelligenceContext {
        lexicon: lex_ref,
        language_model: None,
        morphology: &morph,
        overlay: Some(ov_view),
        allow_possibly_offensive: false,
    };
    let ctx_ov_lm = IntelligenceContext {
        lexicon: lex_ref,
        language_model: Some(lm_ref),
        morphology: &morph,
        overlay: Some(ov_view),
        allow_possibly_offensive: false,
    };

    let morph_words = [
        "नमस्ते",
        "घरहरूको",
        "विद्यार्थीहरूले",
        "गरिरहेका",
        "गर्नुपर्छ",
        "काठमाडौँबाट",
        "नेपालीहरूमा",
        "आउनुहोस्",
        "पढ्दै",
        "नगरेको",
        "अक्षरकीबोर्डमा",
        "अज्ञातशब्दहरू",
    ];
    let rom_words = [
        "gharharuko",
        "nepalko",
        "kathmandubata",
        "garchhu",
        "garnuhos",
        "manisharule",
        "padhdai",
        "aayeko",
        "messiko",
        "sitaulale",
    ];
    let ac_words = [
        "नमते",
        "नेपला",
        "काठमान्डु",
        "विध्यालय",
        "सरकर",
        "मानिश",
        "कम्पुटर",
        "सम्बन्ध",
        "नमस्ते",
        "घरहरु",
    ];
    let prefixes = ["न", "ने", "नेप", "क", "का", "ग", "म", "स", "प्र", "वि"];
    let prev_words = ["मेरो", "नेपाल", "आज", "तपाईं", "पाँच", "गरेको", "सरकार", "म"];

    // Warm caches once before timing
    for w in morph_words {
        let _ = morph.recognise_rich(w, lex_ref, Some(ov_view), false, false);
    }
    for w in ac_words {
        let _ = ac.suggest_detailed(w, Some("मेरो"), None, 5, true, 0.72, false, &ctx_ov_lm, None);
    }

    let mut sink = 0u64;

    let morph_cached_us = measure_us(500, 10_000, || {
        for w in morph_words {
            sink = sink.wrapping_add(u64::from(
                morph
                    .recognise_rich(black_box(w), lex_ref, None, false, false)
                    .weight,
            ));
        }
    }) / morph_words.len() as f64;

    let morph_uncached_us = measure_us(100, 1_000, || {
        for w in morph_words {
            sink = sink.wrapping_add(
                NepaliMorphology::analyze(
                    black_box(w),
                    lex_ref,
                    None,
                    akshar_core::intelligence::Spelling::Variant,
                    false,
                )
                .map_or(0, |a| a.morphs.len() as u64),
            );
        }
    }) / morph_words.len() as f64;

    let verb_form_us = measure_us(500, 5_000, || {
        for w in morph_words {
            sink = sink.wrapping_add(u64::from(NepaliVerbForms::is_finite(black_box(w), lex_ref)));
        }
    }) / morph_words.len() as f64;

    let me_rom_us = measure_us(200, 2_000, || {
        for r in rom_words {
            sink = sink.wrapping_add(
                NepaliMorphologyEngine::decompose_romanized_inflection(
                    black_box(r),
                    lex_ref,
                    Some(ov_view),
                )
                .len() as u64,
            );
        }
    }) / rom_words.len() as f64;

    let ac_edit_cost_us = measure_us(2_000, 20_000, || {
        for w in ac_words {
            sink = sink.wrapping_add(ac.edit_cost(black_box(w), "नमस्ते", 2.0).to_bits());
        }
    }) / ac_words.len() as f64;

    let ac_corr_us = measure_us(50, 500, || {
        for w in ac_words {
            sink = sink.wrapping_add(
                ac.corrections(black_box(w), 5, &ctx_ov, None)
                    .unwrap()
                    .len() as u64,
            );
        }
    }) / ac_words.len() as f64;

    let ac_sug_lm_us = measure_us(50, 500, || {
        for w in ac_words {
            sink = sink.wrapping_add(
                ac.suggest_detailed(
                    black_box(w),
                    Some("मेरो"),
                    None,
                    5,
                    true,
                    0.72,
                    false,
                    &ctx_ov_lm,
                    None,
                )
                .unwrap()
                .len() as u64,
            );
        }
    }) / ac_words.len() as f64;

    let pred_comp_us = measure_us(200, 2_000, || {
        for p in prefixes {
            sink = sink.wrapping_add(
                pred.predict_completions(black_box(p), Some("मेरो"), None, 5, &ctx_ov_lm, None)
                    .unwrap()
                    .len() as u64,
            );
        }
    }) / prefixes.len() as f64;

    let pred_next_lm_us = measure_us(200, 2_000, || {
        for p in prev_words {
            sink = sink.wrapping_add(
                pred.predict_next_words(black_box(p), None, 5, &ctx_ov_lm, None)
                    .unwrap()
                    .len() as u64,
            );
        }
    }) / prev_words.len() as f64;

    let ov_lookup_us = measure_us(2_000, 20_000, || {
        for w in morph_words {
            sink = sink.wrapping_add(
                ov_view
                    .personal_word(black_box(w))
                    .map_or(0, |p| u64::from(p.frequency)),
            );
        }
    }) / morph_words.len() as f64;

    let sens_us = measure_us(2_000, 20_000, || {
        for w in rom_words {
            sink = sink.wrapping_add(u64::from(SensitiveTokenFilter::is_learnable(black_box(w))));
        }
    }) / rom_words.len() as f64;

    println!("\n=== Rust Release Intelligence Timings (Pi 5 aarch64, sink={sink}) ===");
    println!("morph_recognise_cached_us   = {morph_cached_us:.3} us");
    println!("morph_analyze_uncached_us   = {morph_uncached_us:.3} us");
    println!("verb_forms_is_finite_us     = {verb_form_us:.3} us");
    println!("me_decompose_romanized_us   = {me_rom_us:.3} us");
    println!("ac_edit_cost_us             = {ac_edit_cost_us:.3} us");
    println!("ac_corrections_us           = {ac_corr_us:.3} us");
    println!("ac_suggest_with_lm_us       = {ac_sug_lm_us:.3} us");
    println!("pred_completions_us         = {pred_comp_us:.3} us");
    println!("pred_next_words_with_lm_us  = {pred_next_lm_us:.3} us");
    println!("overlay_personal_word_us    = {ov_lookup_us:.3} us");
    println!("sensitive_is_learnable_us   = {sens_us:.3} us");
}
