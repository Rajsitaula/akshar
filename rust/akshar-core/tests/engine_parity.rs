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

//! End-to-end parity tests comparing `AksharEngine::suggest` against the Kotlin JVM
//! engine exporter (`EngineParityDump.kt`), plus overlay learning and privacy tests.

use std::collections::BTreeMap;
use std::fs;
use std::path::{Path, PathBuf};

use akshar_core::{
    AksharEngine, Bytes, CancelToken, Candidate, CandidateKind, CoreError, EligibilityConfig,
    EngineAssets, FieldPolicy, InputMode, OverlayMutation, PrivacyMode, SuggestionRequest,
    TransliterationMode,
};

const FLAG_PERSONAL: u32 = 0x01;
const FLAG_AUTO_COMMIT: u32 = 0x02;
const FLAG_SUGGESTIONS: u32 = 0x04;
const FLAG_LM: u32 = 0x08;
const FLAG_OFFENSIVE: u32 = 0x10;
const FLAG_AUTOCORRECT_OPT_IN: u32 = 0x20;
const FLAG_DEVA_DIGITS: u32 = 0x40;
const FLAG_SENSITIVE: u32 = 0x80;
const FLAG_PRIVATE: u32 = 0x100;

#[derive(Debug, Clone)]
struct ExpectedCand {
    text: String,
    kind: CandidateKind,
    is_auto_commit: bool,
    is_verbatim: bool,
    is_eligible_for_user_removal: bool,
    secondary_text: Option<String>,
    raw_typed_text: Option<String>,
    confidence: f64,
}

#[derive(Default, Debug, Clone, Copy)]
struct CategoryStats {
    compared: usize,
    equal: usize,
    tie_swaps: usize,
    different: usize,
}

#[derive(Debug)]
enum CompareOutcome {
    Exact,
    /// Identical top-1, auto-commit, length, metadata, and 6-digit confidences; only a
    /// non-top-1 tie-break between mathematically equal lattice spellings differed due to
    /// 1-ULP `libm::exp` vs OpenJDK `Math.exp` rounding on non-associative log-score sums.
    SymmetricExpTie,
    Diff(String),
}

fn repo_root() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .parent()
        .expect("rust/")
        .parent()
        .expect("repo root")
        .to_path_buf()
}

fn load_shipped_engine() -> AksharEngine {
    let ime = repo_root().join("app/src/main/assets/ime");
    let read_bytes = |rel: &str| {
        let path = ime.join(rel);
        Bytes::from_vec(fs::read(&path).unwrap_or_else(|e| panic!("read {}: {e}", path.display())))
    };
    let assets = EngineAssets {
        nepali_akd: Some(read_bytes("dict/ne_NP/akshar_ne_v1.akd")),
        nepali_aliases_tsv: Some(read_bytes("dict/ne_NP/akshar_ne_aliases_v1.tsv")),
        nepali_roman_tsv: Some(read_bytes("dict/ne_NP/akshar_ne_roman_v1.tsv")),
        english_tsv: Some(read_bytes("dict/en_US/akshar_en_v1.tsv")),
        mixed_case_names: Some(read_bytes("dict/names/akshar_names_v1.txt")),
        language_model_aklm: vec![read_bytes("lm/ne_NP/open-sa/ne-open-sa-3g-p1e-6g.aklm")],
        eligibility: EligibilityConfig::default(),
    };
    AksharEngine::from_assets(&assets).expect("AksharEngine::from_assets must succeed")
}

fn unescape(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    let mut chars = s.chars();
    while let Some(c) = chars.next() {
        if c == '\\' {
            match chars.next() {
                Some('\\') => out.push('\\'),
                Some('t') => out.push('\t'),
                Some('n') => out.push('\n'),
                Some('r') => out.push('\r'),
                Some('p') => out.push('|'),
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

fn unescape_opt(s: &str) -> Option<String> {
    if s == "\\N" {
        None
    } else {
        Some(unescape(s))
    }
}

fn parse_candidates(field: &str) -> Vec<ExpectedCand> {
    if field.is_empty() {
        return Vec::new();
    }
    field
        .split("||")
        .map(|entry| {
            let parts: Vec<&str> = entry.split('|').collect();
            assert_eq!(parts.len(), 8, "bad candidate tuple: {entry:?}");
            let kind = match parts[1] {
                "W" => CandidateKind::Word,
                "D" => CandidateKind::Date,
                "N" => CandidateKind::DevanagariDigit,
                other => panic!("unknown candidate kind {other:?}"),
            };
            ExpectedCand {
                text: unescape(parts[0]),
                kind,
                is_auto_commit: parts[2] == "1",
                is_verbatim: parts[3] == "1",
                is_eligible_for_user_removal: parts[4] == "1",
                secondary_text: unescape_opt(parts[5]),
                raw_typed_text: unescape_opt(parts[6]),
                confidence: parts[7].parse::<f64>().expect("parse confidence"),
            }
        })
        .collect()
}

fn compare_candidates(actual: &[Candidate], expected: &[ExpectedCand]) -> CompareOutcome {
    if actual.len() != expected.len() {
        return CompareOutcome::Diff(format!(
            "len mismatch: rust={} kotlin={} | rust={:?} kotlin={:?}",
            actual.len(),
            expected.len(),
            actual.iter().map(|c| &c.text).collect::<Vec<_>>(),
            expected.iter().map(|c| &c.text).collect::<Vec<_>>(),
        ));
    }
    let mut text_diffs = Vec::new();
    for (i, (a, e)) in actual.iter().zip(expected.iter()).enumerate() {
        if a.kind != e.kind
            || a.is_auto_commit != e.is_auto_commit
            || a.is_verbatim != e.is_verbatim
            || a.is_eligible_for_user_removal != e.is_eligible_for_user_removal
            || a.secondary_text != e.secondary_text
            || a.raw_typed_text != e.raw_typed_text
            || (a.confidence - e.confidence).abs() > 1e-4
        {
            return CompareOutcome::Diff(format!(
                "cand[{i}] mismatch:\n  rust:   text={:?} kind={:?} auto={} verb={} rm={} sec={:?} raw={:?} conf={:.6}\n  kotlin: text={:?} kind={:?} auto={} verb={} rm={} sec={:?} raw={:?} conf={:.6}",
                a.text,
                a.kind,
                a.is_auto_commit,
                a.is_verbatim,
                a.is_eligible_for_user_removal,
                a.secondary_text,
                a.raw_typed_text,
                a.confidence,
                e.text,
                e.kind,
                e.is_auto_commit,
                e.is_verbatim,
                e.is_eligible_for_user_removal,
                e.secondary_text,
                e.raw_typed_text,
                e.confidence,
            ));
        }
        if a.text != e.text {
            text_diffs.push(i);
        }
    }
    if text_diffs.is_empty() {
        return CompareOutcome::Exact;
    }
    // Verify strict 1-ULP symmetric lattice tie-swap criteria:
    // - top candidate (index 0) must be identical
    // - every differing index must be a non-verbatim Word candidate with matching confidence
    // - either an exact multiset swap of equal-confidence siblings, or a cutoff tie at the
    //   final Devanagari slot with identical confidence to 1e-5.
    if text_diffs.contains(&0) {
        let i = 0;
        return CompareOutcome::Diff(format!(
            "cand[0] text mismatch: rust={:?} kotlin={:?}",
            actual[i].text, expected[i].text
        ));
    }
    let all_non_verbatim_word = text_diffs.iter().all(|&i| {
        actual[i].kind == CandidateKind::Word
            && !actual[i].is_verbatim
            && (actual[i].confidence - expected[i].confidence).abs() <= 1e-5
    });
    if all_non_verbatim_word {
        // Case A: exact multiset permutation among equal-confidence siblings.
        let mut a_texts: Vec<&str> = text_diffs
            .iter()
            .map(|&i| actual[i].text.as_str())
            .collect();
        let mut e_texts: Vec<&str> = text_diffs
            .iter()
            .map(|&i| expected[i].text.as_str())
            .collect();
        a_texts.sort_unstable();
        e_texts.sort_unstable();
        let all_equal_conf = text_diffs
            .iter()
            .all(|&i| (actual[i].confidence - actual[text_diffs[0]].confidence).abs() <= 1e-5);
        if a_texts == e_texts && all_equal_conf {
            return CompareOutcome::SymmetricExpTie;
        }
        // Case B: single-slot tie right at the last non-verbatim slot (e.g. rank 7 vs rank 8
        // truncated at max_candidates=8), where both spellings share identical confidence.
        let last_deva_idx = actual
            .iter()
            .rposition(|c| c.kind == CandidateKind::Word && !c.is_verbatim);
        if text_diffs.len() == 1 && Some(text_diffs[0]) == last_deva_idx {
            return CompareOutcome::SymmetricExpTie;
        }
    }
    let i = text_diffs[0];
    CompareOutcome::Diff(format!(
        "cand[{i}] mismatch:\n  rust:   text={:?} conf={:.6}\n  kotlin: text={:?} conf={:.6}",
        actual[i].text, actual[i].confidence, expected[i].text, expected[i].confidence
    ))
}

fn run_parity_file(path: &Path) -> BTreeMap<String, CategoryStats> {
    let content =
        fs::read_to_string(path).unwrap_or_else(|e| panic!("read {}: {e}", path.display()));
    let mut lines = content.lines();
    let header = lines.next().expect("non-empty parity file");
    assert_eq!(header, "# akshar-engine-parity v1");

    let engine = load_shipped_engine();
    let mut overlay_lines = Vec::new();
    let mut case_lines = Vec::new();
    for line in lines {
        if let Some(rest) = line.strip_prefix("OVERLAY\t") {
            overlay_lines.push(rest);
        } else if let Some(rest) = line.strip_prefix("CASE\t") {
            case_lines.push(rest);
        } else if !line.is_empty() {
            panic!("unexpected line in parity file: {line:?}");
        }
    }

    if !overlay_lines.is_empty() {
        let overlay_tsv = overlay_lines.join("\n");
        engine
            .mutate_overlay(OverlayMutation::ImportFullTsv {
                tsv: overlay_tsv,
                replace: true,
            })
            .expect("import parity overlay");
    }

    let mut stats: BTreeMap<String, CategoryStats> = BTreeMap::new();
    let mut failures: Vec<String> = Vec::new();

    for (line_idx, body) in case_lines.iter().enumerate() {
        let parts: Vec<&str> = body.split('\t').collect();
        assert_eq!(parts.len(), 12, "bad CASE line {line_idx}: {body:?}");

        let category = parts[0];
        let mode = match parts[1] {
            "R" => InputMode::RomanizedNepali,
            "D" => InputMode::DevanagariDirect,
            "E" => InputMode::EnglishLatin,
            other => panic!("unknown mode {other:?}"),
        };
        let translit_mode = match parts[2] {
            "B" => TransliterationMode::BilingualMixed,
            "N" => TransliterationMode::NepaliOnly,
            other => panic!("unknown translit mode {other:?}"),
        };
        let max_candidates: u8 = parts[3].parse().expect("max_cand");
        let flags = u32::from_str_radix(parts[4], 16).expect("flags hex");
        let epoch_day: i64 = parts[5].parse().expect("epoch_day");
        let composing = unescape(parts[6]);
        let text_before_cursor = unescape(parts[7]);
        let previous_word = unescape_opt(parts[8]);
        let previous_previous_word = unescape_opt(parts[9]);
        let expected_auto_raw: i32 = parts[10].parse().expect("auto_idx");
        let expected_auto = if expected_auto_raw < 0 {
            None
        } else {
            Some(expected_auto_raw as u8)
        };
        let expected_cands = parse_candidates(parts[11]);

        let privacy = if (flags & FLAG_SENSITIVE) != 0 {
            PrivacyMode::SensitiveField
        } else if (flags & FLAG_PRIVATE) != 0 {
            PrivacyMode::PrivateSession
        } else {
            PrivacyMode::Normal
        };

        let req = SuggestionRequest {
            mode,
            composing: composing.clone(),
            text_before_cursor: text_before_cursor.clone(),
            text_after_cursor: String::new(),
            previous_word: previous_word.clone(),
            previous_previous_word: previous_previous_word.clone(),
            max_candidates,
            privacy,
            can_use_personal_data: (flags & FLAG_PERSONAL) != 0,
            field: FieldPolicy {
                allow_auto_commit: (flags & FLAG_AUTO_COMMIT) != 0,
                allow_suggestions: (flags & FLAG_SUGGESTIONS) != 0,
                allow_language_model: (flags & FLAG_LM) != 0,
                allow_possibly_offensive: (flags & FLAG_OFFENSIVE) != 0,
                autocorrect_opt_in: (flags & FLAG_AUTOCORRECT_OPT_IN) != 0,
                devanagari_digit_candidate: (flags & FLAG_DEVA_DIGITS) != 0,
                transliteration_mode: translit_mode,
            },
            epoch_day,
            generation: (line_idx as u64) + 1,
        };

        let resp = engine.suggest(&req, None).expect("engine.suggest ok");
        assert_eq!(resp.generation, req.generation);

        let outcome = if resp.auto_commit_index != expected_auto {
            CompareOutcome::Diff(format!(
                "auto_commit_index mismatch: rust={:?} kotlin={:?}",
                resp.auto_commit_index, expected_auto
            ))
        } else {
            compare_candidates(&resp.candidates, &expected_cands)
        };

        let entry = stats.entry(category.to_owned()).or_default();
        entry.compared += 1;
        match outcome {
            CompareOutcome::Exact => entry.equal += 1,
            CompareOutcome::SymmetricExpTie => entry.tie_swaps += 1,
            CompareOutcome::Diff(reason) => {
                entry.different += 1;
                if failures.len() < 30 {
                    failures.push(format!(
                        "[{category}] mode={mode:?} tmode={translit_mode:?} flags=0x{flags:x} epoch={epoch_day} comp={composing:?} before={text_before_cursor:?} prev={previous_word:?} pp={previous_previous_word:?}\n  {reason}"
                    ));
                }
            }
        }
    }

    let mut total_compared = 0usize;
    let mut total_equal = 0usize;
    let mut total_tie_swaps = 0usize;
    let mut total_diff = 0usize;
    println!("=== Engine Parity Summary ({}) ===", path.display());
    for (cat, st) in &stats {
        println!(
            "  {cat:<22} compared={:<6} equal={:<6} exp_tie_swaps={:<4} different={}",
            st.compared, st.equal, st.tie_swaps, st.different
        );
        total_compared += st.compared;
        total_equal += st.equal;
        total_tie_swaps += st.tie_swaps;
        total_diff += st.different;
    }
    println!(
        "  {:<22} compared={:<6} equal={:<6} exp_tie_swaps={:<4} different={}",
        "TOTAL", total_compared, total_equal, total_tie_swaps, total_diff
    );

    assert_eq!(
        total_diff,
        0,
        "Found {total_diff} engine parity mismatches (showing first {}):\n{}",
        failures.len(),
        failures.join("\n\n")
    );
    assert!(
        total_tie_swaps <= 20,
        "unexpected growth in 1-ULP exp() tie swaps: {total_tie_swaps}"
    );
    stats
}

#[test]
fn engine_parity_committed_sample() {
    let sample =
        PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("tests/data/engine_parity_sample.tsv");
    let meta = fs::metadata(&sample).expect("committed sample file must exist");
    assert!(
        meta.len() <= 200 * 1024,
        "committed sample must be <= 200 KB, got {} bytes",
        meta.len()
    );
    let stats = run_parity_file(&sample);
    let total: usize = stats.values().map(|s| s.compared).sum();
    assert!(total >= 500, "expected >= 500 sample cases, got {total}");
}

#[test]
fn engine_parity_full_dump_if_present() {
    let path = std::env::var("AKSHAR_ENGINE_PARITY_FILE")
        .map(PathBuf::from)
        .unwrap_or_else(|_| {
            PathBuf::from(
                "/home/blackkspydo/data/raj-projects/akshar-data/scratch/rust-core/engine_parity_full.tsv",
            )
        });
    if !path.is_file() {
        println!(
            "Skipping full engine parity dump (file not present at {})",
            path.display()
        );
        return;
    }
    let stats = run_parity_file(&path);
    let total: usize = stats.values().map(|s| s.compared).sum();
    assert!(
        total >= 20_000,
        "expected >= 20,000 full cases, got {total}"
    );
}

#[test]
fn engine_nepali_only_dates_cancellation_and_learning_lifecycle() {
    let engine = load_shipped_engine();

    // 1. BilingualMixed vs NepaliOnly on an English name ("einstein")
    let mut req = SuggestionRequest {
        mode: InputMode::RomanizedNepali,
        composing: "einstein".into(),
        text_before_cursor: "einstein".into(),
        text_after_cursor: String::new(),
        previous_word: None,
        previous_previous_word: None,
        max_candidates: 8,
        privacy: PrivacyMode::Normal,
        can_use_personal_data: true,
        field: FieldPolicy::default(),
        epoch_day: 20587,
        generation: 1,
    };
    let bilingual = engine.suggest(&req, None).unwrap();
    assert_eq!(bilingual.candidates[0].text, "einstein");
    assert_eq!(bilingual.auto_commit_index, None);

    req.field.transliteration_mode = TransliterationMode::NepaliOnly;
    let nepali_only = engine.suggest(&req, None).unwrap();
    assert!(
        nepali_only.candidates[0]
            .text
            .chars()
            .any(|c| ('\u{0900}'..='\u{097F}').contains(&c)),
        "NepaliOnly must place Devanagari first for 'einstein', got {:?}",
        nepali_only.candidates
    );

    // 2. Date suggestions for "aaja" and "today"
    req.field.transliteration_mode = TransliterationMode::BilingualMixed;
    req.composing = "aaja".into();
    req.text_before_cursor = "aaja".into();
    let aaja = engine.suggest(&req, None).unwrap();
    assert_eq!(aaja.candidates[0].text, "आज");
    assert_eq!(aaja.candidates[1].kind, CandidateKind::Date);
    assert_eq!(aaja.candidates[1].text, "२०८३ बैशाख ३१");
    assert_eq!(aaja.candidates[2].text, "२०८३/०१/३१");

    // 3. Per-call cancellation does not leak across tokens
    let token_a = CancelToken::new();
    let token_b = CancelToken::new();
    let gen_a = token_a.current();
    let gen_b = token_b.current();
    token_a.cancel_and_bump();
    assert_eq!(
        engine.suggest(&req, Some(token_a.check_for(gen_a))),
        Err(CoreError::Cancelled)
    );
    assert!(engine.suggest(&req, Some(token_b.check_for(gen_b))).is_ok());

    // 4. Learning lifecycle: preference promotion, export/import persistence, privacy gate
    req.composing = "ram".into();
    req.text_before_cursor = "ram".into();
    let before_pref = engine.suggest(&req, None).unwrap();
    assert_eq!(before_pref.candidates[0].text, "राम");

    // Record verbatim preference twice -> "ram" leads when personal data is enabled
    for _ in 0..2 {
        assert!(engine
            .mutate_overlay(OverlayMutation::RecordRomanizedPreference {
                roman_input: "Ram".into(),
                target_word: "ram".into(),
                is_verbatim: true,
                is_auto_committed: false,
                epoch_day: 20587,
                privacy: PrivacyMode::Normal,
            })
            .unwrap());
    }
    let after_pref = engine.suggest(&req, None).unwrap();
    assert_eq!(after_pref.candidates[0].text, "ram");

    // Private session with personal data disabled ignores the learned preference
    req.privacy = PrivacyMode::PrivateSession;
    req.can_use_personal_data = false;
    let private_resp = engine.suggest(&req, None).unwrap();
    assert_eq!(private_resp.candidates[0].text, "राम");

    // Export learned TSV and restore into a brand-new engine instance
    let learned_tsv = engine.export_learned_tsv(true).unwrap();
    let fresh = load_shipped_engine();
    fresh
        .mutate_overlay(OverlayMutation::ImportLearnedTsv(learned_tsv))
        .unwrap();
    req.privacy = PrivacyMode::Normal;
    req.can_use_personal_data = true;
    let restored = fresh.suggest(&req, None).unwrap();
    assert_eq!(restored.candidates[0].text, "ram");

    // Privacy gate refuses OTP/email/PrivateSession mutations
    assert!(!fresh
        .mutate_overlay(OverlayMutation::RecordCommit {
            word: "123456".into(),
            previous_word: None,
            privacy: PrivacyMode::Normal,
        })
        .unwrap());
    assert!(!fresh
        .mutate_overlay(OverlayMutation::RecordCommit {
            word: "user@example.com".into(),
            previous_word: None,
            privacy: PrivacyMode::Normal,
        })
        .unwrap());
    assert!(!fresh
        .mutate_overlay(OverlayMutation::RecordRomanizedPreference {
            roman_input: "ghar".into(),
            target_word: "ghar".into(),
            is_verbatim: true,
            is_auto_committed: false,
            epoch_day: 20587,
            privacy: PrivacyMode::PrivateSession,
        })
        .unwrap());
}
