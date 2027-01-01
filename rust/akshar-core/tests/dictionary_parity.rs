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

//! Parity test suite comparing Rust Part 2 (`dictionary`) outputs against real Kotlin
//! JVM dumps exported by `DictionaryParityDump.kt`.

use std::collections::{BTreeMap, HashMap};
use std::fs::File;
use std::io::{BufRead, BufReader};
use std::path::{Path, PathBuf};

use akshar_core::dictionary::{
    AkdLexicon, AklmModel, CoreLexicon, EligibilityTable, EnglishLexicon, LexiconAliasTable,
    LmText, MixtureLanguageModel,
};
use akshar_core::traits::{
    EnglishLexiconStore, LanguageModelStore, NepaliLexiconStore, OverlayView,
};
use akshar_core::types::{
    Bytes, Candidate, CandidateUse, EligibilityConfig, LexiconEntry, LexiconFeature, PersonalWord,
    RomanizedPreference,
};

fn repo_root() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .parent()
        .expect("rust/")
        .parent()
        .expect("repo root")
        .to_path_buf()
}

fn unesc(s: &str) -> String {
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
                Some('c') => out.push(','),
                Some('k') => out.push(':'),
                Some('s') => out.push(';'),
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

fn esc(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for c in s.chars() {
        match c {
            '\\' => out.push_str("\\\\"),
            '\t' => out.push_str("\\t"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '|' => out.push_str("\\p"),
            ',' => out.push_str("\\c"),
            ':' => out.push_str("\\k"),
            ';' => out.push_str("\\s"),
            other => out.push(other),
        }
    }
    out
}

fn encode_entries(entries: &[LexiconEntry]) -> String {
    entries
        .iter()
        .map(|e| {
            format!(
                "{},{},{},{}",
                esc(&e.word),
                e.frequency,
                e.flags,
                esc(&e.aliases.join(";"))
            )
        })
        .collect::<Vec<_>>()
        .join("|")
}

fn parse_f64_hex(hex: &str) -> f64 {
    f64::from_bits(u64::from_str_radix(hex, 16).expect("f64 hex"))
}

fn parse_f32_hex(hex: &str) -> f32 {
    f32::from_bits(u32::from_str_radix(hex, 16).expect("f32 hex"))
}

fn f64_ulp_diff(a: f64, b: f64) -> u64 {
    if a == b {
        return 0;
    }
    if a.is_nan() || b.is_nan() || a.is_sign_negative() != b.is_sign_negative() {
        return u64::MAX;
    }
    a.to_bits().abs_diff(b.to_bits())
}

fn f32_ulp_diff(a: f32, b: f32) -> u32 {
    if a == b {
        return 0;
    }
    if a.is_nan() || b.is_nan() || a.is_sign_negative() != b.is_sign_negative() {
        return u32::MAX;
    }
    a.to_bits().abs_diff(b.to_bits())
}

/// Deterministic mock overlay matching the `UserLexiconOverlay` built in `DictionaryParityDump.kt`.
struct TestOverlay {
    hello_boost: f64,
    personal: Vec<PersonalWord>,
}

impl TestOverlay {
    fn new(hello_boost: f64) -> Self {
        Self {
            hello_boost,
            personal: vec![
                PersonalWord {
                    word: String::from("akshar"),
                    frequency: 850,
                    locale_tag: String::from("en"),
                    is_explicit: true,
                    confirm_count: 1,
                    last_used_epoch_day: 0,
                },
                PersonalWord {
                    word: String::from("kathmandu"),
                    frequency: 700,
                    locale_tag: String::from("en"),
                    is_explicit: true,
                    confirm_count: 1,
                    last_used_epoch_day: 0,
                },
                PersonalWord {
                    word: String::from("florisboard"),
                    frequency: 600,
                    locale_tag: String::from("en"),
                    is_explicit: true,
                    confirm_count: 1,
                    last_used_epoch_day: 0,
                },
            ],
        }
    }
}

impl OverlayView for TestOverlay {
    fn has_active_data(&self) -> bool {
        true
    }
    fn version(&self) -> u64 {
        1
    }
    fn vocabulary_version(&self) -> u64 {
        1
    }
    fn is_blocked(&self, word: &str) -> bool {
        word.trim().eq_ignore_ascii_case("there")
    }
    fn is_personal_word(&self, word: &str) -> bool {
        let k = word.trim().to_lowercase();
        self.personal.iter().any(|p| p.word == k)
    }
    fn personal_word(&self, word: &str) -> Option<PersonalWord> {
        let k = word.trim().to_lowercase();
        self.personal.iter().find(|p| p.word == k).cloned()
    }
    fn expansion_for(&self, token: &str) -> Option<String> {
        if token.trim().eq_ignore_ascii_case("omw") {
            Some(String::from("on my way"))
        } else {
            None
        }
    }
    fn personal_words_with_prefix(&self, prefix: &str, limit: usize) -> Vec<PersonalWord> {
        let k = prefix.trim().to_lowercase();
        if k.is_empty() || limit == 0 {
            return Vec::new();
        }
        let mut out: Vec<PersonalWord> = self
            .personal
            .iter()
            .filter(|p| p.word.starts_with(&k))
            .cloned()
            .collect();
        out.sort_by(|a, b| {
            b.frequency
                .cmp(&a.frequency)
                .then_with(|| a.word.cmp(&b.word))
        });
        out.truncate(limit);
        out
    }
    fn personal_words_matching_roman(&self, _lower_roman: &str) -> Vec<(PersonalWord, f64)> {
        Vec::new()
    }
    fn personal_words_with_roman_prefix(
        &self,
        _lower_roman: &str,
        _limit: usize,
    ) -> Vec<PersonalWord> {
        Vec::new()
    }
    fn word_usage_boost(&self, word: &str) -> f64 {
        if word.trim().eq_ignore_ascii_case("hello") {
            self.hello_boost
        } else {
            0.0
        }
    }
    fn user_bigram_weight(&self, _previous: &str, _next: &str) -> u16 {
        0
    }
    fn user_next_words(&self, _previous: &str, _limit: usize) -> Vec<(String, u16)> {
        Vec::new()
    }
    fn romanized_preference_boost(&self, _lower_roman: &str, _target: &str) -> f64 {
        0.0
    }
    fn active_romanized_preferences(&self, _lower_roman: &str) -> Vec<RomanizedPreference> {
        Vec::new()
    }
    fn prefers_verbatim_roman(&self, _lower_roman: &str) -> bool {
        false
    }
    fn prefers_nepali_roman(&self, _lower_roman: &str) -> bool {
        false
    }
    fn apply_romanized_choice(&self, _lower_roman: &str, _scores: &mut [(String, f64)]) {}
    fn rejection_count(&self, raw_typed: &str, target: &str) -> u32 {
        if raw_typed.trim().eq_ignore_ascii_case("teh") && target.trim().eq_ignore_ascii_case("the")
        {
            2
        } else {
            0
        }
    }
    fn is_correction_suppressed(&self, raw_typed: &str, target: &str) -> bool {
        self.rejection_count(raw_typed, target) >= 2
    }
    fn all_personal_words(&self) -> Vec<PersonalWord> {
        self.personal.clone()
    }
    fn all_shortcuts(&self) -> Vec<(String, String)> {
        vec![(String::from("omw"), String::from("on my way"))]
    }
}

#[derive(Default)]
struct AreaStats {
    compared: usize,
    equal: usize,
    different: usize,
    max_f32_ulp: u32,
    max_f64_ulp: u64,
    first_diffs: Vec<String>,
}

impl AreaStats {
    fn record(&mut self, ok: bool, detail: impl FnOnce() -> String) {
        self.compared += 1;
        if ok {
            self.equal += 1;
        } else {
            self.different += 1;
            if self.first_diffs.len() < 5 {
                self.first_diffs.push(detail());
            }
        }
    }
}

fn feature_from_ordinal(ord: usize) -> LexiconFeature {
    match ord {
        0 => LexiconFeature::VoiceRecognition,
        1 => LexiconFeature::Transliteration,
        2 => LexiconFeature::GlideTyping,
        3 => LexiconFeature::Autocorrection,
        4 => LexiconFeature::NextWordPrediction,
        5 => LexiconFeature::WordCompletion,
        6 => LexiconFeature::DictionaryLookup,
        other => panic!("unknown LexiconFeature ordinal {other}"),
    }
}

fn use_to_ordinal(u: CandidateUse) -> usize {
    u as usize
}

fn compare_cands_with_ulp(
    got: &[Candidate],
    exp_encoded: &str,
    stats: &mut AreaStats,
    max_allowed_ulp: u64,
) -> (bool, String) {
    let exp_items: Vec<&str> = if exp_encoded.is_empty() {
        Vec::new()
    } else {
        exp_encoded.split('|').collect()
    };
    if got.len() != exp_items.len() {
        return (
            false,
            format!("len got={} exp={}", got.len(), exp_items.len()),
        );
    }
    for (i, (c, exp_item)) in got.iter().zip(exp_items.iter()).enumerate() {
        let p: Vec<&str> = exp_item.split(',').collect();
        let exp_text = unesc(p[0]);
        let exp_conf = parse_f64_hex(p[1]);
        let exp_auto = p[2] == "1";
        let exp_verb = p[3] == "1";
        let ulp = f64_ulp_diff(c.confidence, exp_conf);
        if ulp != u64::MAX && ulp > stats.max_f64_ulp {
            stats.max_f64_ulp = ulp;
        }
        if c.text != exp_text
            || c.is_auto_commit != exp_auto
            || c.is_verbatim != exp_verb
            || ulp > max_allowed_ulp
        {
            return (
                false,
                format!(
                    "idx={i} got=({}, {:016x}, {}, {}) exp=({}, {}, {}, {}) ulp={ulp}",
                    c.text,
                    c.confidence.to_bits(),
                    c.is_auto_commit,
                    c.is_verbatim,
                    exp_text,
                    p[1],
                    exp_auto,
                    exp_verb
                ),
            );
        }
    }
    (true, String::new())
}

fn run_parity_file(path: &Path) {
    let root = repo_root();
    let dict_dir = root.join("app/src/main/assets/ime/dict");
    let lm_path = root.join("app/src/main/assets/ime/lm/ne_NP/open-sa/ne-open-sa-3g-p1e-6g.aklm");
    let fixture_dir = root.join("tools/lm/fixture");

    let akd_bytes = std::fs::read(dict_dir.join("ne_NP/akshar_ne_v1.akd")).expect("read akd");
    let aliases_tsv =
        std::fs::read_to_string(dict_dir.join("ne_NP/akshar_ne_aliases_v1.tsv")).expect("aliases");
    let roman_tsv =
        std::fs::read_to_string(dict_dir.join("ne_NP/akshar_ne_roman_v1.tsv")).expect("roman");
    let en_tsv = std::fs::read_to_string(dict_dir.join("en_US/akshar_en_v1.tsv")).expect("en tsv");
    let names_txt =
        std::fs::read_to_string(dict_dir.join("names/akshar_names_v1.txt")).expect("names txt");
    let lm_main_bytes = std::fs::read(&lm_path).expect("read main aklm");
    let lm_cols_bytes = std::fs::read(fixture_dir.join("tiny-columns.aklm")).expect("tiny-cols");
    let lm_bits_bytes = std::fs::read(fixture_dir.join("tiny-bits.aklm")).expect("tiny-bits");

    let akd = AkdLexicon::from_bytes(Bytes::from_vec(akd_bytes), true).expect("parse akd");
    let alias_table = LexiconAliasTable::parse(&aliases_tsv).with_roman_spellings(&roman_tsv);
    let lexicon = CoreLexicon::starter()
        .with_binary_index(akd.clone())
        .with_aliases(alias_table);
    lexicon.warm_up_indexes();
    let english = EnglishLexicon::from_tsv(&en_tsv, "", &names_txt);
    let lm_main = AklmModel::load(Bytes::from_vec(lm_main_bytes), true).expect("load main lm");
    let lm_cols = AklmModel::load(Bytes::from_vec(lm_cols_bytes), true).expect("load cols lm");
    let lm_bits = AklmModel::load(Bytes::from_vec(lm_bits_bytes), true).expect("load bits lm");
    let lm_mix =
        MixtureLanguageModel::of(vec![lm_main.clone(), lm_bits.clone()], Some(&[0.75, 0.25]))
            .expect("build mixture");

    let elig_off = EligibilityTable::from_tiers_enabled(false);
    let elig_on = EligibilityTable::from_tiers_enabled(true);

    let mut meta_expected: HashMap<String, String> = HashMap::new();
    let mut overlay: Option<TestOverlay> = None;
    let mut stats_by_area: BTreeMap<String, AreaStats> = BTreeMap::new();

    // Exact-bit tolerance: 0 ULPs for all integer/string/AKLM-single operations;
    // up to 4 ULPs allowed only for libm transcendental f64/f32 (`ln`/`exp` in softmax/mixture),
    // and we always print the exact observed max ULP in the report!
    const MAX_TRANSCENDENTAL_F64_ULP: u64 = 4;
    const MAX_TRANSCENDENTAL_F32_ULP: u32 = 2;

    let file = File::open(path).expect("open parity dump");
    let reader = BufReader::with_capacity(1 << 20, file);

    for (line_no, line_res) in reader.lines().enumerate() {
        let line = line_res.expect("read line");
        if line.is_empty() {
            continue;
        }
        let cols: Vec<&str> = line.split('\t').collect();
        let tag = cols[0];
        let stats = stats_by_area.entry(tag.to_owned()).or_default();

        match tag {
            "META" => {
                let key = cols[1];
                let val = unesc(cols[2]);
                if key == "ov.helloBoostHex" {
                    overlay = Some(TestOverlay::new(parse_f64_hex(&val)));
                    stats.record(true, String::new);
                    continue;
                }
                meta_expected.insert(key.to_owned(), val.clone());
                let actual = match key {
                    "ne.wordCount" => lexicon.word_count().to_string(),
                    "ne.recognitionTailCount" => lexicon.recognition_tail_count().to_string(),
                    "ne.starterCount" => lexicon.starter_entries().len().to_string(),
                    "ne.bigramCount" => lexicon.bigram_count().to_string(),
                    "ne.trigramCount" => lexicon.trigram_count().to_string(),
                    "akd.wordCount" => akd.word_count().to_string(),
                    "akd.recognitionTailCount" => akd.recognition_tail_count().to_string(),
                    "akd.romanKeyCount" => akd.roman_key_count().to_string(),
                    "akd.skeletonKeyCount" => akd.skeleton_key_count().to_string(),
                    "akd.mweKeyCount" => akd.mwe_key_count().to_string(),
                    "akd.devaSkeletonKeyCount" => akd.deva_skeleton_key_count().to_string(),
                    "akd.provenance" => akd.provenance().to_owned(),
                    "en.size" => english.size().to_string(),
                    "lm.order" => lm_main.order().to_string(),
                    "lm.vocabSize" => lm_main.vocabulary_size().to_string(),
                    "lm.startState" => lm_main.start_state().to_string(),
                    "lm.sizeBytes" => lm_main.size_bytes().to_string(),
                    "lm.layout" => lm_main.layout().to_string(),
                    "lm.charOrder" => lm_main.character_order().to_string(),
                    "lm.mixWeightHex" => format!("{:08x}", lm_main.mixture_weight().to_bits()),
                    "tiny_cols.order" => lm_cols.order().to_string(),
                    "tiny_cols.vocabSize" => lm_cols.vocabulary_size().to_string(),
                    "tiny_cols.startState" => lm_cols.start_state().to_string(),
                    "tiny_cols.layout" => lm_cols.layout().to_string(),
                    "tiny_bits.order" => lm_bits.order().to_string(),
                    "tiny_bits.vocabSize" => lm_bits.vocabulary_size().to_string(),
                    "tiny_bits.startState" => lm_bits.start_state().to_string(),
                    "tiny_bits.layout" => lm_bits.layout().to_string(),
                    "mix.order" => lm_mix.order().to_string(),
                    "mix.vocabSize" => lm_mix.vocabulary_size().to_string(),
                    "mix.startState" => lm_mix.start_state().to_string(),
                    other => panic!("unknown META key {other}"),
                };
                stats.record(actual == val, || format!("{key}: got={actual} exp={val}"));
            }
            "STARTER" => {
                let idx: usize = cols[1].parse().unwrap();
                let e = &lexicon.starter_entries()[idx];
                let got = format!(
                    "{}\t{}\t{}\t{}",
                    esc(&e.word),
                    e.frequency,
                    e.flags,
                    esc(&e.aliases.join(","))
                );
                let exp = format!("{}\t{}\t{}\t{}", cols[2], cols[3], cols[4], cols[5]);
                stats.record(got == exp, || format!("starter[{idx}] got={got} exp={exp}"));
            }
            "ELIG_META" => {
                let tiers_on = cols[1] == "1";
                let flags: u8 = cols[2].parse().unwrap();
                let exp_rc: u8 = cols[3].parse().unwrap();
                let exp_iw = cols[4] == "1";
                let tbl = if tiers_on { &elig_on } else { &elig_off };
                let ok = tbl.rank_class(flags) == exp_rc && tbl.is_word(flags) == exp_iw;
                stats.record(ok, || {
                    format!(
                        "tiers={tiers_on} flags={flags} got=({}, {}) exp=({exp_rc}, {exp_iw})",
                        tbl.rank_class(flags),
                        tbl.is_word(flags)
                    )
                });
            }
            "ELIG" => {
                let tiers_on = cols[1] == "1";
                let is_personal = cols[2] == "1";
                let allow_off = cols[3] == "1";
                let feat = feature_from_ordinal(cols[4].parse().unwrap());
                let flags: u8 = cols[5].parse().unwrap();
                let exp_rec = cols[6] == "1";
                let exp_use: usize = cols[7].parse().unwrap();
                let exp_corr = cols[8] == "1";
                let tbl = if tiers_on { &elig_on } else { &elig_off };
                let res = if is_personal {
                    tbl.of_personal(feat, flags, allow_off)
                } else {
                    tbl.of(feat, flags, allow_off)
                };
                let ok = res.recognized == exp_rec
                    && use_to_ordinal(res.candidate_use) == exp_use
                    && res.correctable == exp_corr;
                stats.record(ok, || {
                    format!(
                        "elig({tiers_on},{is_personal},{allow_off},{feat:?},{flags}) got={res:?} exp=({exp_rec},{exp_use},{exp_corr})"
                    )
                });
            }
            "AKD_ID" => {
                let id: u32 = cols[1].parse().unwrap();
                let exp_word = unesc(cols[2]);
                let exp_freq: u16 = cols[3].parse().unwrap();
                let exp_flags: u8 = cols[4].parse().unwrap();
                let e = akd.entry_at(id);
                let rt_id = akd.word_id(&exp_word);
                let ok = e.as_ref().is_some_and(|x| {
                    x.word == exp_word && x.frequency == exp_freq && x.flags == exp_flags
                }) && rt_id == Some(id);
                stats.record(ok, || {
                    format!("akd_id[{id}] got=({e:?}, rt={rt_id:?}) exp=({exp_word},{exp_freq},{exp_flags})")
                });
            }
            "NE_WORD" => {
                let w = unesc(cols[1]);
                let e = lexicon.entry(&w);
                let rom = lexicon.romanization_of(&w);
                let got = format!(
                    "{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}",
                    u8::from(lexicon.contains(&w)),
                    u8::from(lexicon.has_record(&w)),
                    u8::from(lexicon.in_recognition_tail(&w)),
                    u8::from(lexicon.is_recognition_only(&w)),
                    lexicon.flags_of(&w).map_or(-1i32, i32::from),
                    lexicon.frequency_of(&w),
                    u8::from(lexicon.is_recognized(&w, None)),
                    e.as_ref().map_or(0, |x| x.frequency),
                    e.as_ref().map_or(-1i32, |x| i32::from(x.flags)),
                    esc(&e.as_ref().map(|x| x.aliases.join(",")).unwrap_or_default()),
                    rom.as_deref().map_or_else(|| String::from("-"), esc),
                );
                let exp = cols[2..].join("\t");
                stats.record(got == exp, || format!("word={w:?} got={got} exp={exp}"));
            }
            "NE_ALIAS" => {
                let inp = unesc(cols[1]);
                let al = lexicon.alias_of(&inp);
                let pref = lexicon.preferred_form_of(&inp, None);
                let got = format!(
                    "{}\t{}\t{}\t{}\t{}",
                    u8::from(al.is_some()),
                    esc(al.as_ref().map_or("", |a| a.input.as_str())),
                    esc(al.as_ref().map_or("", |a| a.preferred.as_str())),
                    al.as_ref().map_or(-1i32, |a| a.kind as i32),
                    esc(pref.as_deref().unwrap_or("")),
                );
                let exp = cols[2..].join("\t");
                stats.record(got == exp, || format!("alias({inp:?}) got={got} exp={exp}"));
            }
            "NE_ROMAN_LISTED" => {
                let k = unesc(cols[1]);
                let got = esc(&lexicon.listed_roman_spellings(&k).join(" "));
                let exp = cols[2];
                stats.record(got == exp, || {
                    format!("roman_listed({k:?}) got={got} exp={exp}")
                });
            }
            "NE_PREFIX" => {
                let p = unesc(cols[1]);
                let lim: usize = cols[2].parse().unwrap();
                let got = encode_entries(&lexicon.words_with_prefix(&p, lim));
                let exp = cols[3];
                stats.record(got == exp, || {
                    format!("prefix({p:?},{lim}) got={got} exp={exp}")
                });
            }
            "AKD_ROMAN_LOOSE" => {
                let k = unesc(cols[1]);
                let lim: usize = cols[2].parse().unwrap();
                let got = encode_entries(&akd.lookup_roman_loose_key(&k, lim));
                let exp = cols[3];
                stats.record(got == exp, || {
                    format!("akd_loose({k:?}) got={got} exp={exp}")
                });
            }
            "AKD_ROMAN_SKEL" => {
                let sk = unesc(cols[1]);
                let lim: usize = cols[2].parse().unwrap();
                let got = encode_entries(&akd.lookup_roman_skeleton(&sk, lim));
                let exp = cols[3];
                stats.record(got == exp, || {
                    format!("akd_skel({sk:?}) got={got} exp={exp}")
                });
            }
            "NE_ROMAN_PREFIX" => {
                let p = unesc(cols[1]);
                let lim: usize = cols[2].parse().unwrap();
                let strict = cols[3] == "1";
                let got = if strict {
                    encode_entries(&lexicon.roman_prefix_entries(&p, lim, true))
                } else {
                    encode_entries(&akd.roman_prefix_entries(&p, lim, false))
                };
                let exp = cols[4];
                stats.record(got == exp, || {
                    format!("roman_prefix({p:?}, strict={strict}) got={got} exp={exp}")
                });
            }
            "AKD_DEVA_SKEL" => {
                let sk = unesc(cols[1]);
                let lim: usize = cols[2].parse().unwrap();
                let got = encode_entries(&akd.lookup_devanagari_skeleton(&sk, lim));
                let exp = cols[3];
                stats.record(got == exp, || {
                    format!("akd_dsk({sk:?}) got={got} exp={exp}")
                });
            }
            "NE_DEVA_SKEL_CANDS" => {
                let w = unesc(cols[1]);
                let lim: usize = cols[2].parse().unwrap();
                let got = encode_entries(&lexicon.deva_skeleton_candidates(&w, lim));
                let exp = cols[3];
                stats.record(got == exp, || format!("ne_dsk({w:?}) got={got} exp={exp}"));
            }
            "NE_MWE" => {
                let w = unesc(cols[1]);
                let lim: usize = cols[2].parse().unwrap();
                let got = lexicon
                    .mwe_next_words(&w, lim)
                    .into_iter()
                    .map(|(t, wt)| format!("{}:{wt}", esc(&t)))
                    .collect::<Vec<_>>()
                    .join("|");
                let exp = cols[3];
                stats.record(got == exp, || format!("mwe({w:?}) got={got} exp={exp}"));
            }
            "NE_BIGRAM" => {
                let a = unesc(cols[1]);
                let b = unesc(cols[2]);
                let exp: u16 = cols[3].parse().unwrap();
                let got = lexicon.bigram_weight(&a, &b);
                stats.record(got == exp, || {
                    format!("bigram({a},{b}) got={got} exp={exp}")
                });
            }
            "NE_TRIGRAM" => {
                let a = unesc(cols[1]);
                let b = unesc(cols[2]);
                let c = unesc(cols[3]);
                let exp: u16 = cols[4].parse().unwrap();
                let got = lexicon.trigram_weight(&a, &b, &c);
                stats.record(got == exp, || {
                    format!("trigram({a},{b},{c}) got={got} exp={exp}")
                });
            }
            "NE_NEXT_WEIGHTS" => {
                let pp = unesc(cols[1]);
                let prev = unesc(cols[2]);
                let pp_opt = if pp.is_empty() {
                    None
                } else {
                    Some(pp.as_str())
                };
                let got = lexicon
                    .next_word_weights(pp_opt, &prev)
                    .into_iter()
                    .map(|(w, wt)| format!("{}:{wt}", esc(&w)))
                    .collect::<Vec<_>>()
                    .join("|");
                let exp = cols[3];
                stats.record(got == exp, || {
                    format!("next_weights({pp:?},{prev:?}) got={got} exp={exp}")
                });
            }
            "NE_SWIPE" => {
                let lim: usize = cols[1].parse().unwrap();
                let min_f: u16 = cols[2].parse().unwrap();
                let allow_off = cols[3] == "1";
                let got = encode_entries(&lexicon.swipe_entries(lim, min_f, allow_off));
                let exp = cols[4];
                stats.record(got == exp, || {
                    format!(
                        "swipe({lim},{min_f},{allow_off}) len got={} exp={}",
                        got.len(),
                        exp.len()
                    )
                });
            }
            "NE_TOP" => {
                let lim: usize = cols[1].parse().unwrap();
                let allow_off = cols[2] == "1";
                let got = encode_entries(&lexicon.top_entries(lim, allow_off));
                let exp = cols[3];
                stats.record(got == exp, || {
                    format!(
                        "top({lim},{allow_off}) len got={} exp={}",
                        got.len(),
                        exp.len()
                    )
                });
            }
            "NE_MISSPELL" => {
                let inp = unesc(cols[1]);
                let got = lexicon
                    .misspelled_words(&inp)
                    .into_iter()
                    .map(|m| {
                        format!(
                            "{},{},{},{:016x},{}",
                            esc(&m.entry.word),
                            m.entry.frequency,
                            m.entry.flags,
                            m.distance.to_bits(),
                            u8::from(m.is_confident)
                        )
                    })
                    .collect::<Vec<_>>()
                    .join("|");
                let exp = cols[2];
                stats.record(got == exp, || {
                    format!("misspell({inp:?}) got={got} exp={exp}")
                });
            }
            "NE_LOOKUP_ROMANIZED" => {
                let inp = unesc(cols[1]);
                let got = lexicon
                    .lookup_romanized(&inp)
                    .into_iter()
                    .map(|m| {
                        format!(
                            "{},{},{},{:016x},{},{},{},{},{}",
                            esc(&m.entry.word),
                            m.entry.frequency,
                            m.entry.flags,
                            m.quality.to_bits(),
                            u8::from(m.explicit_alias),
                            u8::from(m.auto_exact),
                            esc(&m.romanization),
                            u8::from(m.in_core_lexicon),
                            u8::from(m.listed_spelling),
                        )
                    })
                    .collect::<Vec<_>>()
                    .join("|");
                let exp = cols[2];
                stats.record(got == exp, || {
                    format!("lookup_romanized({inp:?}) got={got} exp={exp}")
                });
            }
            "EN_WORD" => {
                let w = unesc(cols[1]);
                let got = format!(
                    "{}\t{}\t{}",
                    u8::from(english.is_known_word(&w)),
                    english.frequency_of(&w),
                    u8::from(english.is_possibly_offensive(&w)),
                );
                let exp = cols[2..].join("\t");
                stats.record(got == exp, || format!("en_word({w:?}) got={got} exp={exp}"));
            }
            "EN_NAME" => {
                let t = unesc(cols[1]);
                let exp = cols[2] == "1";
                let got = english.is_mixed_case_name(&t);
                stats.record(got == exp, || format!("en_name({t:?}) got={got} exp={exp}"));
            }
            "EN_BIGRAM" => {
                let p = unesc(cols[1]);
                let n = unesc(cols[2]);
                let exp: u16 = cols[3].parse().unwrap();
                let got = english.bigram_weight(&p, &n);
                stats.record(got == exp, || format!("en_bg({p},{n}) got={got} exp={exp}"));
            }
            "EN_TOP" => {
                let lim: usize = cols[1].parse().unwrap();
                let allow_off = cols[2] == "1";
                let got = english
                    .top_words(lim, allow_off)
                    .into_iter()
                    .map(|(w, wt)| format!("{}:{:016x}", esc(&w), wt.to_bits()))
                    .collect::<Vec<_>>()
                    .join("|");
                let exp = cols[3];
                stats.record(got == exp, || {
                    format!(
                        "en_top({lim},{allow_off}) len got={} exp={}",
                        got.len(),
                        exp.len()
                    )
                });
            }
            "EN_SUGGEST" | "EN_SUGGEST_OV" => {
                let comp = unesc(cols[1]);
                let prev = unesc(cols[2]);
                let prev_opt = if prev.is_empty() {
                    None
                } else {
                    Some(prev.as_str())
                };
                let max_c: usize = cols[3].parse().unwrap();
                let allow_off = cols[4] == "1";
                let ac = cols[5] == "1";
                let ov_ref: Option<&dyn OverlayView> = if tag == "EN_SUGGEST_OV" {
                    overlay.as_ref().map(|o| o as &dyn OverlayView)
                } else {
                    None
                };
                let got = english
                    .suggest(&comp, prev_opt, max_c, allow_off, ac, ov_ref)
                    .expect("english suggest");
                let (ok, detail) =
                    compare_cands_with_ulp(&got, cols[6], stats, MAX_TRANSCENDENTAL_F64_ULP);
                stats.record(ok, || {
                    format!("en_suggest({comp:?},{prev_opt:?},{max_c},{allow_off},{ac}) {detail}")
                });
            }
            "EN_SPELL" => {
                let word = unesc(cols[1]);
                let prev = unesc(cols[2]);
                let prev_opt = if prev.is_empty() {
                    None
                } else {
                    Some(prev.as_str())
                };
                let max_s: usize = cols[3].parse().unwrap();
                let allow_off = cols[4] == "1";
                let got = english
                    .spell_check(&word, prev_opt, max_s, allow_off, None)
                    .expect("spell_check")
                    .join(",");
                let exp = unesc(cols[5]);
                stats.record(got == exp, || {
                    format!("en_spell({word:?}) got={got} exp={exp}")
                });
            }
            "LM_VOCAB" => {
                let id: u32 = cols[1].parse().unwrap();
                let exp_w = cols[2];
                let exp_rt: i32 = cols[3].parse().unwrap();
                let got_w = lm_main.word_of(id);
                let got_rt = got_w
                    .as_deref()
                    .map_or(-1i32, |w| lm_main.word_id(w) as i32);
                let got_w_enc = got_w.as_deref().map_or_else(|| String::from("-"), esc);
                let ok = got_w_enc == exp_w && got_rt == exp_rt;
                stats.record(ok, || {
                    format!("lm_vocab[{id}] got=({got_w_enc},{got_rt}) exp=({exp_w},{exp_rt})")
                });
            }
            "LM_WORDID" => {
                let w = unesc(cols[1]);
                let exp: u32 = cols[2].parse().unwrap();
                let got = lm_main.word_id(&w);
                stats.record(got == exp, || {
                    format!("lm_wordid({w:?}) got={got} exp={exp}")
                });
            }
            "LM_STEP" => {
                let m_name = cols[1];
                let st: u64 = cols[2].parse().unwrap();
                let wid: u32 = cols[3].parse().unwrap();
                let exp_next: u64 = cols[4].parse().unwrap();
                let exp_lp = parse_f32_hex(cols[5]);
                let exp_lpe = parse_f32_hex(cols[6]);
                let (got_next, got_lp, got_lpe, ulp_tol) = match m_name {
                    "main" => (
                        lm_main.next_state(st, wid),
                        lm_main.log_prob(st, wid),
                        lm_main.log_prob_end(st),
                        0u32,
                    ),
                    "cols" => (
                        lm_cols.next_state(st, wid),
                        lm_cols.log_prob(st, wid),
                        lm_cols.log_prob_end(st),
                        0u32,
                    ),
                    "bits" => (
                        lm_bits.next_state(st, wid),
                        lm_bits.log_prob(st, wid),
                        lm_bits.log_prob_end(st),
                        0u32,
                    ),
                    "mix" => (
                        lm_mix.next_state(st, wid),
                        lm_mix.log_prob(st, wid),
                        lm_mix.log_prob_end(st),
                        MAX_TRANSCENDENTAL_F32_ULP,
                    ),
                    other => panic!("unknown LM model {other}"),
                };
                let u1 = f32_ulp_diff(got_lp, exp_lp);
                let u2 = f32_ulp_diff(got_lpe, exp_lpe);
                if u1 != u32::MAX && u1 > stats.max_f32_ulp {
                    stats.max_f32_ulp = u1;
                }
                if u2 != u32::MAX && u2 > stats.max_f32_ulp {
                    stats.max_f32_ulp = u2;
                }
                let ok = got_next == exp_next && u1 <= ulp_tol && u2 <= ulp_tol;
                stats.record(ok, || {
                    format!(
                        "lm_step({m_name},{st},{wid}) got=({got_next},{:08x},{:08x}) exp=({exp_next},{},{}) ulp=({u1},{u2})",
                        got_lp.to_bits(),
                        got_lpe.to_bits(),
                        cols[5],
                        cols[6]
                    )
                });
            }
            "LM_UNK" => {
                let m_name = cols[1];
                let st: u64 = cols[2].parse().unwrap();
                let w = unesc(cols[3]);
                let exp_lp = parse_f32_hex(cols[4]);
                let (got_lp, ulp_tol) = match m_name {
                    "main" => (lm_main.unknown_word_log_prob(st, &w), 0u32),
                    "cols" => (lm_cols.unknown_word_log_prob(st, &w), 0u32),
                    "bits" => (lm_bits.unknown_word_log_prob(st, &w), 0u32),
                    "mix" => (
                        lm_mix.unknown_word_log_prob(st, &w),
                        MAX_TRANSCENDENTAL_F32_ULP,
                    ),
                    other => panic!("unknown LM model {other}"),
                };
                let u = f32_ulp_diff(got_lp, exp_lp);
                if u != u32::MAX && u > stats.max_f32_ulp {
                    stats.max_f32_ulp = u;
                }
                stats.record(u <= ulp_tol, || {
                    format!(
                        "lm_unk({m_name},{st},{w:?}) got={:08x} exp={} ulp={u}",
                        got_lp.to_bits(),
                        cols[4]
                    )
                });
            }
            "LM_PREDICT" => {
                let m_name = cols[1];
                let st: u64 = cols[2].parse().unwrap();
                let lim: usize = cols[3].parse().unwrap();
                let (preds, ulp_tol) = match m_name {
                    "main" => (lm_main.predict(st, lim), 0u32),
                    "cols" => (lm_cols.predict(st, lim), 0u32),
                    "bits" => (lm_bits.predict(st, lim), 0u32),
                    "mix" => (lm_mix.predict(st, lim), MAX_TRANSCENDENTAL_F32_ULP),
                    other => panic!("unknown LM model {other}"),
                };
                let exp_items: Vec<&str> = if cols[4].is_empty() {
                    Vec::new()
                } else {
                    cols[4].split('|').collect()
                };
                let mut ok = preds.len() == exp_items.len();
                let mut diff_msg = String::new();
                if ok {
                    for (i, (p, e_item)) in preds.iter().zip(exp_items.iter()).enumerate() {
                        let parts: Vec<&str> = e_item.split(',').collect();
                        let exp_id: u32 = parts[0].parse().unwrap();
                        let exp_w = unesc(parts[1]);
                        let exp_lp = parse_f32_hex(parts[2]);
                        let u = f32_ulp_diff(p.log_prob, exp_lp);
                        if u != u32::MAX && u > stats.max_f32_ulp {
                            stats.max_f32_ulp = u;
                        }
                        if p.word_id != exp_id || p.word != exp_w || u > ulp_tol {
                            ok = false;
                            diff_msg = format!(
                                "idx={i} got=({},{},{:08x}) exp=({exp_id},{exp_w},{}) ulp={u}",
                                p.word_id,
                                p.word,
                                p.log_prob.to_bits(),
                                parts[2]
                            );
                            break;
                        }
                    }
                } else {
                    diff_msg = format!("len got={} exp={}", preds.len(), exp_items.len());
                }
                stats.record(ok, || format!("lm_predict({m_name},{st},{lim}) {diff_msg}"));
            }
            "LM_TEXT" => {
                let txt = unesc(cols[1]);
                let sents = LmText::sentences(&txt)
                    .into_iter()
                    .map(|s| s.into_iter().map(|t| esc(&t)).collect::<Vec<_>>().join(" "))
                    .collect::<Vec<_>>()
                    .join("||");
                let ctx = LmText::context_tokens(&txt)
                    .into_iter()
                    .map(|t| esc(&t))
                    .collect::<Vec<_>>()
                    .join(" ");
                let first_tok = txt.split(' ').next().unwrap_or("");
                let wk = esc(LmText::word_key(first_tok).as_ref());
                let nt = esc(&LmText::normalize_token(first_tok));
                let imw = u8::from(LmText::is_model_word(first_tok));
                let got = format!("{sents}\t{ctx}\t{wk}\t{nt}\t{imw}");
                let exp = cols[2..].join("\t");
                stats.record(got == exp, || {
                    format!("lm_text(line={line_no}) got={got} exp={exp}")
                });
            }
            other => panic!("unknown parity tag {other} on line {}", line_no + 1),
        }
    }

    let mut total_compared = 0usize;
    let mut total_equal = 0usize;
    let mut total_diff = 0usize;
    println!("\n=== Dictionary Parity Report ({}) ===", path.display());
    println!(
        "{:<22} {:>10} {:>10} {:>10} {:>10} {:>10}",
        "Area", "Compared", "Equal", "Different", "MaxF32Ulp", "MaxF64Ulp"
    );
    for (area, st) in &stats_by_area {
        total_compared += st.compared;
        total_equal += st.equal;
        total_diff += st.different;
        println!(
            "{:<22} {:>10} {:>10} {:>10} {:>10} {:>10}",
            area, st.compared, st.equal, st.different, st.max_f32_ulp, st.max_f64_ulp
        );
        for d in &st.first_diffs {
            eprintln!("  DIFF [{area}]: {d}");
        }
    }
    println!(
        "{:<22} {:>10} {:>10} {:>10}",
        "TOTAL", total_compared, total_equal, total_diff
    );
    assert!(total_compared > 0, "no parity rows checked");
    assert_eq!(total_diff, 0, "found {total_diff} parity differences");
    let _ = EligibilityConfig::default();
}

#[test]
fn ci_sample_parity_matches_kotlin() {
    let sample =
        PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("tests/data/dictionary_parity_sample.tsv");
    if !sample.is_file() {
        eprintln!(
            "SKIP ci_sample_parity_matches_kotlin: sample file absent at {}",
            sample.display()
        );
        return;
    }
    let akd_path = repo_root().join("app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.akd");
    if !akd_path.is_file() {
        eprintln!(
            "SKIP ci_sample_parity_matches_kotlin: shipped assets absent at {}",
            akd_path.display()
        );
        return;
    }
    run_parity_file(&sample);
}

#[test]
fn full_kotlin_parity_matches_zero_diff() {
    let default_path = PathBuf::from(
        "/home/blackkspydo/data/raj-projects/akshar-data/scratch/rust-core/dictionary_parity_full.tsv",
    );
    let path = match std::env::var("AKSHAR_DICTIONARY_PARITY_FILE") {
        Ok(p) if !p.trim().is_empty() => PathBuf::from(p),
        _ => default_path,
    };
    if !path.is_file() {
        eprintln!(
            "SKIP full_kotlin_parity_matches_zero_diff: parity dump not found at {} \
             (generate via DictionaryParityDump.kt with -Dakshar.rustparity.dictionary.out=...)",
            path.display()
        );
        return;
    }
    run_parity_file(&path);
}
