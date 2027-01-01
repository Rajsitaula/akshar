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
use akshar_core::translit::numbers::{self, NumberOptions};
use akshar_core::translit::phonetics::{loose_key, romanize};
use akshar_core::translit::DevanagariUnicodeProcessor;

fn unesc(s: &str) -> String {
    if !s.contains('\\') {
        return s.to_owned();
    }
    let mut out = String::with_capacity(s.len());
    let mut chars = s.chars();
    while let Some(c) = chars.next() {
        if c == '\\' {
            match chars.next() {
                Some('\\') => out.push('\\'),
                Some('t') => out.push('\t'),
                Some('n') => out.push('\n'),
                Some('r') => out.push('\r'),
                Some('0') => out.push('\0'),
                Some(other) => {
                    out.push('\\');
                    out.push(other);
                }
                None => out.push('\\'),
            }
        } else {
            out.push(c);
        }
    }
    out
}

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
    let dir = std::env::var("AKSHAR_TRANSLIT_PARITY_DIR")
        .map(PathBuf::from)
        .unwrap_or_else(|_| {
            PathBuf::from(
                "/home/blackkspydo/data/raj-projects/akshar-data/scratch/rust-core/translit-parity",
            )
        });
    if !dir.join("unicode.tsv").is_file() {
        eprintln!("SKIPPED bench_translit_hot_paths: parity dir missing");
        return;
    }

    let mut norm_inputs = Vec::with_capacity(20_000);
    for line in BufReader::new(File::open(dir.join("unicode.tsv")).unwrap()).lines() {
        let line = line.unwrap();
        if let Some(rest) = line.strip_prefix("NORM\t") {
            if let Some(inp) = rest.split('\t').next() {
                norm_inputs.push(unesc(inp));
                if norm_inputs.len() >= 20_000 {
                    break;
                }
            }
        }
    }

    let mut loose_inputs = Vec::with_capacity(10_000);
    for line in BufReader::new(File::open(dir.join("phonetics.tsv")).unwrap()).lines() {
        let line = line.unwrap();
        if let Some(rest) = line.strip_prefix("LOOSE\t") {
            if let Some(inp) = rest.split('\t').next() {
                loose_inputs.push(unesc(inp));
                if loose_inputs.len() >= 10_000 {
                    break;
                }
            }
        }
    }

    let mut lattice_inputs = Vec::with_capacity(2_000);
    for line in BufReader::new(File::open(dir.join("lattice.tsv")).unwrap()).lines() {
        let line = line.unwrap();
        if let Some(rest) = line.strip_prefix("LATTICE\t") {
            if let Some(inp) = rest.split('\t').next() {
                lattice_inputs.push(unesc(inp));
                if lattice_inputs.len() >= 2_000 {
                    break;
                }
            }
        }
    }

    let mut num_inputs = Vec::with_capacity(2_000);
    for line in BufReader::new(File::open(dir.join("numbers.tsv")).unwrap()).lines() {
        let line = line.unwrap();
        if let Some(rest) = line.strip_prefix("NUM_NORM\t") {
            let cols: Vec<&str> = rest.split('\t').collect();
            if cols.len() >= 10 {
                num_inputs.push(unesc(cols[8]));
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
    bench("romanize", norm_inputs.len(), 3, 7, || {
        let mut acc = 0usize;
        for w in &norm_inputs {
            acc += romanize(black_box(w)).len();
        }
        acc
    });
    bench("loose_key", loose_inputs.len(), 3, 7, || {
        let mut acc = 0usize;
        for w in &loose_inputs {
            acc += loose_key(black_box(w)).len();
        }
        acc
    });
    bench("lattice_enh", lattice_inputs.len(), 2, 5, || {
        let mut acc = 0usize;
        for w in &lattice_inputs {
            acc += lattice::generate(black_box(w), 8, true).len();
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
