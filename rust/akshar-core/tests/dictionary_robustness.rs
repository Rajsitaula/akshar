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

//! Robustness, round-trip, and fixture tests for Part 2 (`dictionary`).

use std::path::PathBuf;

use akshar_core::dictionary::{
    devanagari_skeleton, encode_akd, load_english_lexicon, load_language_model,
    load_nepali_lexicon, parse_bigrams_tsv, parse_dictionary_tsv, with_recognition_tail,
    AkdLexicon, AklmModel, CoreLexicon, DictionaryRow, EnglishLexicon, LexiconAliasTable, LmText,
    MixedCaseNames, MixtureLanguageModel, SortedLines,
};
use akshar_core::traits::{EnglishLexiconStore, LanguageModelStore, NepaliLexiconStore};
use akshar_core::types::{Bytes, EligibilityConfig, LexiconAliasKind};
use akshar_core::CoreError;

/// Deterministic xorshift64* PRNG for seeded fuzz tests (zero external deps).
struct Rng(u64);

impl Rng {
    fn next_u64(&mut self) -> u64 {
        let mut x = self.0;
        x ^= x >> 12;
        x ^= x << 25;
        x ^= x >> 27;
        self.0 = x;
        x.wrapping_mul(0x2545_F491_4F6C_DD1D)
    }

    fn next_usize(&mut self, bound: usize) -> usize {
        (self.next_u64() as usize) % bound
    }

    fn fill_bytes(&mut self, buf: &mut [u8]) {
        for chunk in buf.chunks_mut(8) {
            let v = self.next_u64().to_le_bytes();
            chunk.copy_from_slice(&v[..chunk.len()]);
        }
    }
}

fn repo_root() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .parent()
        .expect("rust/")
        .parent()
        .expect("repo root")
        .to_path_buf()
}

#[test]
fn akd_encode_tail_and_decode_round_trip() {
    let rows = vec![
        DictionaryRow {
            word: String::from("नमस्ते"),
            frequency: 960,
            flags: 1 << 4,
        },
        DictionaryRow {
            word: String::from("नेपाल"),
            frequency: 950,
            flags: 5 << 4,
        },
        DictionaryRow {
            word: String::from("गर्\u{200D}यो"),
            frequency: 750,
            flags: 3 << 4,
        },
        DictionaryRow {
            word: String::from("नेपाली"),
            frequency: 800,
            flags: 1 << 4,
        },
        DictionaryRow {
            word: String::from("क\u{0902}\u{093E}म"), // non-canonical -> canonicalized on encode
            frequency: 200,
            flags: 2 << 4,
        },
    ];
    let mwes = vec![(
        String::from("नेपाल"),
        vec![(String::from("सरकार"), 180), (String::from("देश"), 90)],
    )];
    let raw = encode_akd(&rows, &mwes, "unit-test-v1", 2).expect("encode_akd");
    let with_tail = with_recognition_tail(&raw, &["अज्ञातशब्द", "दुर्लभशब्द", "नेपाल"])
        .expect("with_recognition_tail");

    let akd = AkdLexicon::from_bytes(Bytes::from_vec(with_tail.clone()), true).expect("decode");
    assert_eq!(akd.word_count(), 5);
    assert_eq!(akd.recognition_tail_count(), 2); // नेपाल already in word table
    assert_eq!(akd.provenance(), "unit-test-v1");
    assert!(akd.contains("नमस्ते"));
    assert!(akd.has_record("नमस्ते"));
    assert!(!akd.in_recognition_tail("नमस्ते"));

    assert!(akd.contains("अज्ञातशब्द"));
    assert!(!akd.has_record("अज्ञातशब्द"));
    assert!(akd.in_recognition_tail("अज्ञातशब्द"));
    let tail_entry = akd.entry("अज्ञातशब्द").expect("tail entry");
    assert_eq!(tail_entry.frequency, 1);
    assert_eq!(
        tail_entry.flags,
        akshar_core::dictionary::akd::RECOGNITION_TAIL_FLAGS
    );

    assert_eq!(
        akd.mwe_next_words("नेपाल", 8),
        vec![(String::from("सरकार"), 180), (String::from("देश"), 90),]
    );
    assert_eq!(akd.words_with_prefix("नेप", 10).len(), 2);
    assert!(!akd.lookup_roman_loose_key("namaste", 10).is_empty());
    assert!(!akd.lookup_roman_skeleton("nmst", 10).is_empty());
    assert!(!akd
        .lookup_devanagari_skeleton(&devanagari_skeleton("नमस्ते"), 10)
        .is_empty());

    // Double tail must fail cleanly.
    assert!(with_recognition_tail(&with_tail, &["अर्को"]).is_err());
}

#[test]
fn akd_rejects_truncated_corrupted_and_random_inputs_without_panicking() {
    let rows = vec![
        DictionaryRow {
            word: String::from("नमस्ते"),
            frequency: 960,
            flags: 1 << 4,
        },
        DictionaryRow {
            word: String::from("नेपाल"),
            frequency: 950,
            flags: 5 << 4,
        },
        DictionaryRow {
            word: String::from("काठमाडौँ"),
            frequency: 850,
            flags: 5 << 4,
        },
    ];
    let raw = encode_akd(&rows, &[], "fuzz", 2).expect("encode");
    let valid = with_recognition_tail(&raw, &["अज्ञात"]).expect("tail");

    // Every strict prefix must return Err.
    for len in 0..valid.len() {
        let res = AkdLexicon::from_bytes(Bytes::from_vec(valid[..len].to_vec()), true);
        assert!(res.is_err(), "truncated len={len} should fail");
        let res_nocrc = AkdLexicon::from_bytes(Bytes::from_vec(valid[..len].to_vec()), false);
        if let Ok(akd) = res_nocrc {
            // Even if a header-only check passes without CRC, no lookup may panic.
            let _ = akd.contains("नमस्ते");
            let _ = akd.words_with_prefix("न", 10);
            let _ = akd.lookup_roman_loose_key("namaste", 10);
            let _ = akd.lookup_roman_skeleton("nmst", 10);
            let _ = akd.roman_prefix_entries("na", 10, true);
            let _ = akd.lookup_devanagari_skeleton("नमसत", 10);
            let _ = akd.mwe_next_words("नेपाल", 8);
            let _ = akd.in_recognition_tail("अज्ञात");
        }
    }

    // Flipping every single payload byte (48..) and critical header bytes (magic/version/blockSize/
    // counts/offsets/CRC) must return Err with verify_checksum = true (bytes 8..11 are unused high
    // header_flags bits outside CRC coverage).
    for pos in 0..valid.len() {
        let mut mutated = valid.clone();
        mutated[pos] ^= 0x55;
        let res = AkdLexicon::from_bytes(Bytes::from_vec(mutated), true);
        if !(8..=10).contains(&pos) {
            assert!(res.is_err(), "mutated byte at {pos} should fail");
        }
    }

    // Bad CRC specifically yields ChecksumMismatch.
    let mut bad_crc = valid.clone();
    bad_crc[40] ^= 1;
    assert!(matches!(
        AkdLexicon::from_bytes(Bytes::from_vec(bad_crc), true),
        Err(CoreError::ChecksumMismatch { format: "AKD1", .. })
    ));

    // 500 seeded random buffers must all return Err without panicking.
    let mut rng = Rng(0xDEAD_BEEF_1234_5678);
    for _ in 0..500 {
        let len = rng.next_usize(1024);
        let mut buf = vec![0u8; len];
        rng.fill_bytes(&mut buf);
        if len >= 4 && rng.next_usize(3) == 0 {
            buf[0..4].copy_from_slice(b"AKD1");
        }
        let _ = AkdLexicon::from_bytes(Bytes::from_vec(buf.clone()), true);
        if let Ok(akd) = AkdLexicon::from_bytes(Bytes::from_vec(buf), false) {
            let _ = akd.contains("नेपाल");
            let _ = akd.words_with_prefix("न", 8);
            let _ = akd.in_recognition_tail("नेपाल");
        }
    }
}

#[test]
fn aklm_fixture_parity_and_corruption_robustness() {
    let fixture_dir = repo_root().join("tools/lm/fixture");
    if !fixture_dir.is_dir() {
        eprintln!("SKIP: tools/lm/fixture not present");
        return;
    }

    let cols_bytes = std::fs::read(fixture_dir.join("tiny-columns.aklm")).expect("tiny-columns");
    let bits_bytes = std::fs::read(fixture_dir.join("tiny-bits.aklm")).expect("tiny-bits");
    let expected_tsv =
        std::fs::read_to_string(fixture_dir.join("tiny.expected.tsv")).expect("tiny.expected.tsv");

    let m_cols = AklmModel::load(Bytes::from_vec(cols_bytes.clone()), true).expect("load cols");
    let m_bits = AklmModel::load(Bytes::from_vec(bits_bytes.clone()), true).expect("load bits");

    assert_eq!(m_cols.layout(), 1);
    assert_eq!(m_bits.layout(), 2);
    assert_eq!(m_cols.order(), 3);
    assert_eq!(m_bits.order(), 3);
    assert_eq!(m_cols.character_order(), 3);
    assert_eq!(m_bits.character_order(), 3);
    assert_eq!(m_cols.vocabulary_size(), 45);
    assert_eq!(m_bits.vocabulary_size(), 45);
    assert!(m_cols.metadata_json().contains("\"format\": \"AKLM/1\""));

    let model_of = |name: &str| match name {
        "tiny-columns" => &m_cols,
        "tiny-bits" => &m_bits,
        other => panic!("unexpected fixture model {other}"),
    };
    let state_of = |m: &AklmModel, prefix: &str| {
        let mut st = m.start_state();
        if prefix != "-" {
            for tok in prefix.split(' ') {
                st = m.next_state(st, m.word_id(tok));
            }
        }
        st
    };

    let mut checked_rows = 0usize;
    for line in expected_tsv.lines() {
        if line.is_empty() || line.starts_with('#') {
            continue;
        }
        let cols: Vec<&str> = line.split('\t').collect();
        match cols[0] {
            "W" => {
                let m = model_of(cols[1]);
                let exp: u32 = cols[3].parse().expect("word id");
                assert_eq!(m.word_id(cols[2]), exp, "word_id({})", cols[2]);
                checked_rows += 1;
            }
            "P" => {
                let m = model_of(cols[1]);
                let st = state_of(m, cols[2]);
                let got = if cols[3] == "</s>" {
                    m.log_prob_end(st)
                } else {
                    m.log_prob(st, m.word_id(cols[3]))
                };
                let exp: f64 = cols[4].parse().expect("prob");
                assert!(
                    (f64::from(got) - exp).abs() < 2e-5,
                    "{} P({}|{}) got={} exp={}",
                    cols[1],
                    cols[3],
                    cols[2],
                    got,
                    exp
                );
                checked_rows += 1;
            }
            "U" => {
                let m = model_of(cols[1]);
                let st = state_of(m, cols[2]);
                let got = m.unknown_word_log_prob(st, cols[3]);
                let exp: f64 = cols[4].parse().expect("unk prob");
                assert!(
                    (f64::from(got) - exp).abs() < 2e-5,
                    "{} U({}|{}) got={} exp={}",
                    cols[1],
                    cols[3],
                    cols[2],
                    got,
                    exp
                );
                checked_rows += 1;
            }
            "T" => {
                let m = model_of(cols[1]);
                let want: Vec<(u32, f64)> = cols[3]
                    .split(' ')
                    .map(|item| {
                        let (id, lp) = item.split_once(':').expect("id:lp");
                        (id.parse().expect("id"), lp.parse().expect("lp"))
                    })
                    .collect();
                let got = m.predict(state_of(m, cols[2]), want.len());
                assert_eq!(got.len(), want.len());
                for (g, (exp_id, exp_lp)) in got.iter().zip(want.iter()) {
                    assert_eq!(g.word_id, *exp_id, "{} predict after {}", cols[1], cols[2]);
                    assert!((f64::from(g.log_prob) - exp_lp).abs() < 2e-5);
                    assert_eq!(m.word_of(g.word_id).as_deref(), Some(g.word.as_str()));
                }
                checked_rows += 1;
            }
            "K" => {
                let text = cols[1].replace("\\t", "\t").replace("\\n", "\n");
                let got = LmText::sentences(&text)
                    .into_iter()
                    .map(|s| s.join(" "))
                    .collect::<Vec<_>>()
                    .join(" / ");
                assert_eq!(got, cols[2], "LmText::sentences({})", cols[1]);
                checked_rows += 1;
            }
            _ => {}
        }
    }
    assert!(checked_rows > 50, "expected > 50 checked fixture rows");

    // Mixture over tiny-columns + tiny-bits via loader.
    let loaded = load_language_model(&[
        Bytes::from_vec(cols_bytes.clone()),
        Bytes::from_vec(bits_bytes.clone()),
    ])
    .expect("load mixture");
    assert_eq!(loaded.vocabulary_size(), 45);
    assert_eq!(loaded.order(), 3);
    assert!(!loaded.predict(loaded.start_state(), 5).is_empty());

    // Direct MixtureLanguageModel validation checks.
    assert!(MixtureLanguageModel::of(vec![], None).is_err());
    assert!(MixtureLanguageModel::of(vec![m_cols.clone()], Some(&[0.0])).is_err());
    assert!(MixtureLanguageModel::of(vec![m_cols.clone()], Some(&[f32::NAN])).is_err());
    assert!(MixtureLanguageModel::of(vec![m_cols.clone()], Some(&[f32::INFINITY])).is_err());

    // Corruption & truncation checks on both layouts.
    for valid in [&cols_bytes, &bits_bytes] {
        // Every truncated prefix at key offsets + sampled prefixes must fail.
        for len in (0..valid.len()).step_by(37) {
            assert!(
                AklmModel::load(Bytes::from_vec(valid[..len].to_vec()), true).is_err(),
                "truncated AKLM len={len} should fail"
            );
        }
        // Single-byte flips across header & payload must fail CRC.
        for pos in (0..valid.len()).step_by(71) {
            let mut mutated = valid.clone();
            mutated[pos] ^= 0xFF;
            assert!(
                AklmModel::load(Bytes::from_vec(mutated), true).is_err(),
                "mutated AKLM byte at {pos} should fail"
            );
        }
        // Bad CRC returns ChecksumMismatch.
        let mut bad_crc = valid.clone();
        bad_crc[12] ^= 1;
        assert!(matches!(
            AklmModel::load(Bytes::from_vec(bad_crc), true),
            Err(CoreError::ChecksumMismatch { format: "AKLM", .. })
        ));
    }

    // 500 seeded random buffers must all return Err without panicking.
    let mut rng = Rng(0xCAFE_BABE_9876_5432);
    for _ in 0..500 {
        let len = rng.next_usize(1024);
        let mut buf = vec![0u8; len];
        rng.fill_bytes(&mut buf);
        if len >= 12 && rng.next_usize(3) == 0 {
            buf[0..4].copy_from_slice(b"AKLM");
            buf[4..6].copy_from_slice(&1u16.to_le_bytes());
            buf[8..12].copy_from_slice(&(len as u32).to_le_bytes());
        }
        let _ = AklmModel::load(Bytes::from_vec(buf.clone()), true);
        let _ = AklmModel::load(Bytes::from_vec(buf), false);
    }
}

#[test]
fn text_parsers_and_queries_never_panic_on_malformed_or_random_input() {
    let weird_inputs = [
        "",
        "\u{FEFF}",
        "\r\r\n\n\t\t",
        "# only comment",
        "# only comment\nno_tab_at_eof",
        "word\t999999999999999999999\t-999",
        "a\t0\t999999",
        "\0\0\0\t\0\t\0",
        "🎉🚀\t100\t0",
        "क\u{094D}\u{094D}\u{093E}\u{0901}\u{0902}\u{200D}\u{200C}\u{0958}",
    ];
    for text in weird_inputs {
        let sl = SortedLines::from_text(text);
        let _ = sl.contains(text);
        let _ = sl.value_of(text);
        let _ = sl.value_of("no_tab_at_eof");

        let al = LexiconAliasTable::parse(text).with_roman_spellings(text);
        let _ = al.alias_of(text);
        let _ = al.preferred_of(text);
        let _ = al.words_spelled(text);

        let nm = MixedCaseNames::from_text(text);
        let _ = nm.contains(text);
        let _ = nm.contains("ESewa");

        let rows = parse_dictionary_tsv(text, 100, None);
        let bgs = parse_bigrams_tsv(text);
        let eng = EnglishLexicon::from_tsv(text, text, text);
        let _ = eng.is_known_word(text);
        let _ = eng.suggest(text, Some(text), 5, false, true, None);
        let _ = eng.spell_check(text, Some(text), 5, false, None);

        let ne = CoreLexicon::from_text(text, text, text).merge_rows(&rows, false);
        let _ = bgs;
        let _ = ne.entry(text);
        let _ = ne.words_with_prefix(text, 8);
        let _ = ne.misspelled_words(text);
        let _ = ne.lookup_romanized(text);

        let _ = LmText::sentences(text);
        let _ = LmText::context_tokens(text);
        let _ = LmText::normalize_token(text);
    }

    // Verify alias parsing edge cases.
    let table = LexiconAliasTable::parse(
        "\u{FEFF}# akshar-aliases-v1\n\
         गऱ्यो\tगर्~यो\teyelash\n\
         गऱ्यो\tअर्को\tmisspelling\n\
         नेपाल\tनेपाल\tvariant\n\
         गलत\tसही\tmisspelling\n\
         क\u{0902}\u{093E}\tकाम\tunknown-kind\n",
    );
    assert_eq!(table.size(), 3);
    let a1 = table.alias_of("गऱ्यो").expect("eyelash alias");
    assert_eq!(a1.preferred, "गर्\u{200D}यो");
    assert_eq!(a1.kind, LexiconAliasKind::Eyelash);
    let a2 = table
        .alias_of("क\u{093E}\u{0902}")
        .expect("normalized input lookup");
    assert_eq!(a2.preferred, "काम");
    assert_eq!(a2.kind, LexiconAliasKind::Other);

    // Loaders on empty/minimal inputs.
    let ne = load_nepali_lexicon(None, Some(""), Some(""), EligibilityConfig::default())
        .expect("starter ne");
    assert!(ne.contains("नमस्ते"));
    let en = load_english_lexicon(Some("# empty\n"), Some("# empty\n")).expect("fallback en");
    assert!(en.is_known_word("hello"));
}
