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

//! Opt-in release timing harness (`--ignored --nocapture`) comparing Rust `akshar-core::translit`
//! hot paths against Kotlin on the exact same inputs from the parity dump.

use std::fs::File;
use std::hint::black_box;
use std::io::{BufRead, BufReader};
use std::path::PathBuf;
use std::time::Instant;

use akshar_core::traits::UnicodeProcessor;
use akshar_core::translit::lattice;
use akshar_core::translit::nikit::orthographic_key;
use akshar_core::translit::numbers::{self, NumberOptions};
use akshar_core::translit::phonetics::{loose_key, romanize};
use akshar_core::translit::DevanagariUnicodeProcessor;

fn bench<F: FnMut() -> usize>(name: &str, ops: usize, warmup: usize, repeats: usize, mut f: F) {
    let mut sink = 0usize;
    for _ in 0..warmup {
        sink = sink.wrapping_add(f());
    }
    let mut times_ns = Vec::with_capacity(repeats);
    for _ in 0..repeats {
        let t0 = Instant::now();
        sink = sink.wrapping_add(f());
        times_ns.push(t0.elapsed().as_nanos());
    }
    times_ns.sort_unstable();
    let median_ns = times_ns[repeats / 2] as f64;
    let us_per_op = median_ns / 1000.0 / (ops as f64);
    println!(
        "RS_BENCH\t{name}\tops={ops}\trepeats={repeats}\tmedian_us_per_op={us_per_op:.3}\tsink={}",
        black_box(sink)
    );
}

#[test]
#[ignore]
fn bench_translit_hot_paths() {
    let repo_root = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .parent()
        .unwrap()
        .parent()
        .unwrap()
        .to_path_buf();
    let dict_tsv = repo_root.join("app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.tsv");
    let roman_tsv = repo_root.join("app/src/main/assets/ime/dict/ne_NP/akshar_ne_roman_v1.tsv");
    let parity_dir = std::env::var("AKSHAR_TRANSLIT_PARITY_DIR")
        .map(PathBuf::from)
        .unwrap_or_else(|_| {
            PathBuf::from(
                "/home/blackkspydo/data/raj-projects/akshar-data/scratch/rust-core/translit-parity",
            )
        });
    if !dict_tsv.is_file() || !roman_tsv.is_file() || !parity_dir.join("numbers.tsv").is_file() {
        eprintln!("SKIPPED bench_translit_hot_paths: dictionary or parity dump files missing");
        return;
    }

    let norm_inputs: Vec<String> = BufReader::new(File::open(&dict_tsv).unwrap())
        .lines()
        .skip(1)
        .filter_map(|l| {
            let line = l.ok()?;
            let w = line.split('\t').next()?;
            (!w.is_empty()).then(|| w.to_owned())
        })
        .take(20_000)
        .collect();

    let roman_rows: Vec<String> = BufReader::new(File::open(&roman_tsv).unwrap())
        .lines()
        .skip(1)
        .filter_map(|l| {
            let line = l.ok()?;
            let w = line.split('\t').next()?;
            (!w.is_empty()).then(|| w.to_owned())
        })
        .take(10_000)
        .collect();
    let lattice_inputs = &roman_rows[..2_000.min(roman_rows.len())];

    let mut num_inputs = Vec::with_capacity(2_000);
    for line in BufReader::new(File::open(parity_dir.join("numbers.tsv")).unwrap()).lines() {
        let line = line.unwrap();
        if let Some(rest) = line.strip_prefix("NUM_NORM\t") {
            let cols: Vec<&str> = rest.split('\t').collect();
            if cols.len() >= 10 {
                num_inputs.push(cols[8].to_owned());
                if num_inputs.len() >= 2_000 {
                    break;
                }
            }
        }
    }

    let proc = DevanagariUnicodeProcessor;
    bench("normalize_devanagari", norm_inputs.len(), 3, 7, || {
        let mut acc = 0usize;
        for w in &norm_inputs {
            acc += proc.normalize_devanagari(black_box(w)).len();
        }
        acc
    });
    bench("compose_preeti_full", 5_000, 3, 7, || {
        let mut acc = 0usize;
        for _ in 0..5_000 {
            let a = proc
                .compose(black_box("व्य\u{200C}ि"), black_box("क"), true, true)
                .unwrap();
            acc += a.insert_text.len();
        }
        acc
    });
    let norm_mids: Vec<u32> = norm_inputs
        .iter()
        .map(|w| (w.encode_utf16().count() / 2) as u32)
        .collect();
    bench("akshara_prev_next", norm_inputs.len(), 3, 7, || {
        let mut acc = 0usize;
        for (w, &mid) in norm_inputs.iter().zip(&norm_mids) {
            acc += proc.previous_akshara_boundary(black_box(w), mid).unwrap() as usize;
            acc += proc.next_akshara_boundary(black_box(w), mid).unwrap() as usize;
        }
        acc
    });
    bench("romanize", norm_inputs.len(), 3, 7, || {
        let mut acc = 0usize;
        for w in &norm_inputs {
            acc += romanize(black_box(w)).len();
        }
        acc
    });
    bench("loose_key", roman_rows.len(), 3, 7, || {
        let mut acc = 0usize;
        for w in &roman_rows {
            acc += loose_key(black_box(w)).len();
        }
        acc
    });
    bench("lattice_enh", lattice_inputs.len(), 2, 5, || {
        let mut acc = 0usize;
        for w in lattice_inputs {
            acc += lattice::generate(black_box(w), 8, true).len();
        }
        acc
    });
    bench("nikit_hdkey", norm_inputs.len(), 3, 7, || {
        let mut acc = 0usize;
        for w in &norm_inputs {
            acc += orthographic_key(black_box(w)).len();
        }
        acc
    });
    bench("numbers_normalize", num_inputs.len(), 2, 5, || {
        let mut acc = 0usize;
        for s in &num_inputs {
            acc += numbers::normalize(black_box(s), NumberOptions::DEFAULT).len();
        }
        acc
    });
}
