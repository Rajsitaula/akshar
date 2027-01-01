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

//! Opt-in release timing benchmark for Part 2 (`dictionary`) hot functions.
//! Does nothing unless `AKSHAR_DICT_BENCH=1` is set in the environment.

use std::hint::black_box;
use std::path::PathBuf;
use std::time::Instant;

use akshar_core::dictionary::{
    devanagari_skeleton, AkdLexicon, AklmModel, CoreLexicon, EnglishLexicon, LexiconAliasTable,
};
use akshar_core::traits::{EnglishLexiconStore, LanguageModelStore, NepaliLexiconStore};
use akshar_core::types::Bytes;

fn repo_root() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .parent()
        .expect("rust/")
        .parent()
        .expect("repo root")
        .to_path_buf()
}

fn measure_us<F: FnMut()>(warmup: usize, iters: usize, mut f: F) -> f64 {
    for _ in 0..warmup {
        f();
    }
    let start = Instant::now();
    for _ in 0..iters {
        f();
    }
    let elapsed_ns = start.elapsed().as_nanos() as f64;
    elapsed_ns / (iters as f64) / 1000.0
}

#[test]
fn run_dictionary_benchmarks_if_enabled() {
    if std::env::var("AKSHAR_DICT_BENCH").as_deref() != Ok("1") {
        return;
    }

    let root = repo_root();
    let dict_dir = root.join("app/src/main/assets/ime/dict");
    let lm_path = root.join("app/src/main/assets/ime/lm/ne_NP/open-sa/ne-open-sa-3g-p1e-6g.aklm");

    let akd_raw = std::fs::read(dict_dir.join("ne_NP/akshar_ne_v1.akd")).expect("akd");
    let aliases_tsv =
        std::fs::read_to_string(dict_dir.join("ne_NP/akshar_ne_aliases_v1.tsv")).expect("aliases");
    let roman_tsv =
        std::fs::read_to_string(dict_dir.join("ne_NP/akshar_ne_roman_v1.tsv")).expect("roman");
    let en_tsv = std::fs::read_to_string(dict_dir.join("en_US/akshar_en_v1.tsv")).expect("en_tsv");
    let names_txt =
        std::fs::read_to_string(dict_dir.join("names/akshar_names_v1.txt")).expect("names");
    let lm_raw = std::fs::read(&lm_path).expect("lm");

    let akd_bytes = Bytes::from_vec(akd_raw);
    let lm_bytes = Bytes::from_vec(lm_raw);

    // Cold load timings (5 repeats, zero-copy Arc<Bytes> matching Kotlin ByteArray ref).
    let akd_load_ms = measure_us(1, 5, || {
        let a = AkdLexicon::from_bytes(akd_bytes.clone(), true).unwrap();
        black_box(a.word_count());
    }) / 1000.0;
    let en_load_ms = measure_us(1, 5, || {
        let e = EnglishLexicon::from_tsv(&en_tsv, "", &names_txt);
        black_box(e.size());
    }) / 1000.0;
    let lm_load_ms = measure_us(1, 5, || {
        let m = AklmModel::load(lm_bytes.clone(), true).unwrap();
        black_box(m.vocabulary_size());
    }) / 1000.0;

    let akd = AkdLexicon::from_bytes(akd_bytes, true).unwrap();
    let alias_table = LexiconAliasTable::parse(&aliases_tsv).with_roman_spellings(&roman_tsv);
    let lexicon = CoreLexicon::starter()
        .with_binary_index(akd.clone())
        .with_aliases(alias_table);
    lexicon.warm_up_indexes();
    let english = EnglishLexicon::from_tsv(&en_tsv, "", &names_txt);
    let lm = AklmModel::load(lm_bytes, true).unwrap();

    // Deterministic hot-path probe sets (shared with Kotlin timing runner).
    let deva_words = [
        "नमस्ते",
        "नेपाल",
        "काठमाडौँ",
        "तपाईं",
        "गर्\u{200D}यो",
        "सरकार",
        "विद्यालय",
        "नेपाली",
        "मानिस",
        "प्रयोग",
        "अज्ञातशब्द",
        "असफलता",
    ];
    let deva_prefixes = ["न", "ने", "नेप", "क", "का", "ग", "त", "स", "प्र", "वि"];
    let roman_loose = [
        "namaste", "nepal", "katmandu", "tapai", "garc", "sarkar", "bidyalay", "nepali", "manis",
        "prayog",
    ];
    let roman_skels = [
        "nmst", "npl", "ktmnd", "tp", "grc", "srkr", "bdly", "npl", "mns", "pryg",
    ];
    let roman_prefixes = [
        "nam", "nep", "kat", "tap", "gar", "sar", "bid", "man", "pra", "ham",
    ];
    let deva_skels: Vec<String> = deva_words.iter().map(|w| devanagari_skeleton(w)).collect();
    let en_suggest_inputs = [
        "teh",
        "helo",
        "recieve",
        "definately",
        "seperate",
        "hello",
        "hel",
        "compu",
        "tomorow",
        "nepal",
    ];
    let lm_states: Vec<u64> = ["नेपाल", "मेरो", "तपाईं", "सरकार", "आज", "म", "घर", "यो"]
        .iter()
        .map(|w| lm.next_state(lm.start_state(), lm.word_id(w)))
        .collect();
    let lm_wids: Vec<u32> = deva_words.iter().map(|w| lm.word_id(w)).collect();

    let akd_word_id_us = measure_us(2_000, 50_000, || {
        for w in deva_words {
            black_box(akd.word_id(w));
        }
    }) / deva_words.len() as f64;

    let ne_entry_us = measure_us(2_000, 50_000, || {
        for w in deva_words {
            black_box(lexicon.entry(w));
        }
    }) / deva_words.len() as f64;

    let ne_prefix_us = measure_us(500, 10_000, || {
        for p in deva_prefixes {
            black_box(lexicon.words_with_prefix(p, 16));
        }
    }) / deva_prefixes.len() as f64;

    let akd_roman_loose_us = measure_us(500, 20_000, || {
        for k in roman_loose {
            black_box(akd.lookup_roman_loose_key(k, 64));
        }
    }) / roman_loose.len() as f64;

    let akd_roman_skel_us = measure_us(500, 10_000, || {
        for sk in roman_skels {
            black_box(akd.lookup_roman_skeleton(sk, 64));
        }
    }) / roman_skels.len() as f64;

    let ne_roman_prefix_us = measure_us(500, 10_000, || {
        for p in roman_prefixes {
            black_box(lexicon.roman_prefix_entries(p, 16, true));
        }
    }) / roman_prefixes.len() as f64;

    let akd_deva_skel_us = measure_us(500, 10_000, || {
        for sk in &deva_skels {
            black_box(akd.lookup_devanagari_skeleton(sk, 64));
        }
    }) / deva_skels.len() as f64;

    let ne_swipe_ms = measure_us(1, 5, || {
        black_box(lexicon.swipe_entries(32_000, 5, false));
    }) / 1000.0;

    let en_known_us = measure_us(5_000, 100_000, || {
        for w in en_suggest_inputs {
            black_box(english.is_known_word(w));
        }
    }) / en_suggest_inputs.len() as f64;

    let en_suggest_us = measure_us(200, 2_000, || {
        for w in en_suggest_inputs {
            black_box(
                english
                    .suggest(w, Some("the"), 8, false, true, None)
                    .unwrap(),
            );
        }
    }) / en_suggest_inputs.len() as f64;

    let en_top_ms = measure_us(1, 10, || {
        black_box(english.top_words(20_000, false));
    }) / 1000.0;

    let lm_word_id_us = measure_us(5_000, 100_000, || {
        for w in deva_words {
            black_box(lm.word_id(w));
        }
    }) / deva_words.len() as f64;

    let lm_log_prob_us = measure_us(5_000, 100_000, || {
        for &st in &lm_states {
            for &wid in &lm_wids {
                black_box(lm.log_prob(st, wid));
            }
        }
    }) / (lm_states.len() * lm_wids.len()) as f64;

    let lm_predict_us = measure_us(200, 5_000, || {
        for &st in &lm_states {
            black_box(lm.predict(st, 8));
        }
    }) / lm_states.len() as f64;

    println!("\n=== Rust Dictionary Timings (release, Pi 5 aarch64) ===");
    println!("akd_load_ms        = {akd_load_ms:.3} ms");
    println!("en_load_ms         = {en_load_ms:.3} ms");
    println!("lm_load_ms         = {lm_load_ms:.3} ms");
    println!("akd_word_id_us     = {akd_word_id_us:.3} us");
    println!("ne_entry_us        = {ne_entry_us:.3} us");
    println!("ne_prefix_us       = {ne_prefix_us:.3} us");
    println!("akd_roman_loose_us = {akd_roman_loose_us:.3} us");
    println!("akd_roman_skel_us  = {akd_roman_skel_us:.3} us");
    println!("ne_roman_prefix_us = {ne_roman_prefix_us:.3} us");
    println!("akd_deva_skel_us   = {akd_deva_skel_us:.3} us");
    println!("ne_swipe_32k_ms    = {ne_swipe_ms:.3} ms");
    println!("en_known_us        = {en_known_us:.3} us");
    println!("en_suggest_us      = {en_suggest_us:.3} us");
    println!("en_top_20k_ms      = {en_top_ms:.3} ms");
    println!("lm_word_id_us      = {lm_word_id_us:.3} us");
    println!("lm_log_prob_us     = {lm_log_prob_us:.3} us");
    println!("lm_predict_8_us    = {lm_predict_us:.3} us");
}
