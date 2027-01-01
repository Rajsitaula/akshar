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

//! Parity test suite comparing Rust Part 4 (`intelligence`, without voice) outputs against
//! real Kotlin JVM dumps exported by `IntelligenceParityDump.kt`.

use std::collections::{BTreeMap, HashMap};
use std::fs::File;
use std::io::{BufRead, BufReader};
use std::path::{Path, PathBuf};

use akshar_core::dictionary::{load_language_model, load_nepali_lexicon};
use akshar_core::intelligence::verb_forms::{Finiteness, Person};
use akshar_core::intelligence::{
    BakamanKeyMapper, BakamanVariant, FormCell, GeneratorOptions, GeneratorRefusal, LemmaClass,
    MorphAnalysis, MorphTag, NepaliAutocorrectEngine, NepaliFormGenerator, NepaliMorphology,
    NepaliMorphologyEngine, NepaliVerbForms, NepaliWordForms, NepaliWordPredictor,
    PersonalizationNormalizer, PreviousWordKind, PreviousWordKinds, RichWordRecognition,
    RomanContextClassTable, RomanContextConfig, RomanContextRule, RomanizedChoice, RootClass,
    SensitiveTokenFilter, Spelling, SpellingConfidence, TypingLanguageModel,
    TypingLanguageModelConfig, UserLexiconOverlay, VerbFeatures, VerbTense, WordSupport,
};
use akshar_core::traits::{
    AutocorrectEngineTrait, IntelligenceContext, LanguageModelStore, NepaliLexiconStore,
    OverlayView, WordPredictorTrait,
};
use akshar_core::types::{
    Bytes, Candidate, CandidateUse, EligibilityConfig, LexiconFeature, LexiconTier,
};

fn repo_root() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .parent()
        .expect("rust/")
        .parent()
        .expect("repo root")
        .to_path_buf()
}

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

fn load_assets() -> (Box<dyn NepaliLexiconStore>, Box<dyn LanguageModelStore>) {
    let root = repo_root();
    let dict = root.join("app/src/main/assets/ime/dict/ne_NP");
    let akd = std::fs::read(dict.join("akshar_ne_v1.akd")).expect("read akshar_ne_v1.akd");
    let aliases =
        std::fs::read_to_string(dict.join("akshar_ne_aliases_v1.tsv")).expect("read aliases");
    let roman = std::fs::read_to_string(dict.join("akshar_ne_roman_v1.tsv")).expect("read roman");
    let lex = load_nepali_lexicon(
        Some(Bytes::from_vec(akd)),
        Some(&aliases),
        Some(&roman),
        kotlin_default_eligibility(),
    )
    .expect("load nepali lexicon");

    let lm_bytes = std::fs::read(
        root.join("app/src/main/assets/ime/lm/ne_NP/open-sa/ne-open-sa-3g-p1e-6g.aklm"),
    )
    .expect("read aklm");
    let lm = load_language_model(&[Bytes::from_vec(lm_bytes)]).expect("load aklm");
    (lex, lm)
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
            '@' => out.push_str("\\a"),
            '/' => out.push_str("\\f"),
            other => out.push(other),
        }
    }
    out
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
                Some('a') => out.push('@'),
                Some('f') => out.push('/'),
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

fn opt_str(s: &str) -> Option<String> {
    if s == "<NONE>" {
        None
    } else {
        Some(unesc(s))
    }
}

fn to_hex(bytes: &[u8]) -> String {
    const HEX: &[u8; 16] = b"0123456789abcdef";
    let mut out = String::with_capacity(bytes.len() * 2);
    for &b in bytes {
        out.push(HEX[(b >> 4) as usize] as char);
        out.push(HEX[(b & 0x0F) as usize] as char);
    }
    out
}

fn fmt_d(v: f64) -> String {
    if v.is_nan() {
        return String::from("NaN");
    }
    if v == f64::INFINITY {
        return String::from("Inf");
    }
    if v == f64::NEG_INFINITY {
        return String::from("-Inf");
    }
    let v = if v == 0.0 { 0.0 } else { v };
    let s = format!("{v}");
    if !s.contains('.') && !s.contains('e') && !s.contains('E') {
        format!("{s}.0")
    } else {
        s
    }
}

fn parse_d(s: &str) -> f64 {
    match s {
        "NaN" => f64::NAN,
        "Inf" => f64::INFINITY,
        "-Inf" => f64::NEG_INFINITY,
        _ => s.parse::<f64>().unwrap_or(f64::NAN),
    }
}

#[derive(Default)]
struct FloatAudit {
    total: usize,
    bit_exact: usize,
    ulp_1: usize,
    ulp_2_to_4: usize,
    max_ulp: u64,
}

fn ulp_distance(a: f64, b: f64) -> u64 {
    let a = if a == 0.0 { 0.0 } else { a };
    let b = if b == 0.0 { 0.0 } else { b };
    let ai = a.to_bits() as i64;
    let bi = b.to_bits() as i64;
    let ao = if ai < 0 { i64::MIN - ai } else { ai };
    let bo = if bi < 0 { i64::MIN - bi } else { bi };
    ao.abs_diff(bo)
}

fn floats_equal_strict(got: f64, exp: f64, audit: &mut FloatAudit) -> bool {
    audit.total += 1;
    if got.is_nan() && exp.is_nan() {
        audit.bit_exact += 1;
        return true;
    }
    let g = if got == 0.0 { 0.0 } else { got };
    let e = if exp == 0.0 { 0.0 } else { exp };
    if g.to_bits() == e.to_bits() {
        audit.bit_exact += 1;
        return true;
    }
    if g.is_infinite() || e.is_infinite() || g.is_nan() || e.is_nan() {
        return false;
    }
    let ulp = ulp_distance(g, e);
    if ulp > audit.max_ulp {
        audit.max_ulp = ulp;
    }
    if ulp == 1 {
        audit.ulp_1 += 1;
        true
    } else if ulp <= 4 {
        audit.ulp_2_to_4 += 1;
        true
    } else {
        false
    }
}

fn spelling_name(s: Spelling) -> &'static str {
    match s {
        Spelling::Standard => "STANDARD",
        Spelling::Variant => "VARIANT",
        Spelling::Joined => "JOINED",
        Spelling::Alternative => "ALTERNATIVE",
        Spelling::Misspelt => "MISSPELT",
    }
}

fn root_class_name(c: RootClass) -> &'static str {
    match c {
        RootClass::Nominal => "NOMINAL",
        RootClass::NominalO => "NOMINAL_O",
        RootClass::Pronoun => "PRONOUN",
        RootClass::Marker => "MARKER",
        RootClass::Numeral => "NUMERAL",
        RootClass::VerbConsonant => "VERB_CONSONANT",
        RootClass::VerbCluster => "VERB_CLUSTER",
        RootClass::VerbI => "VERB_I",
        RootClass::VerbU => "VERB_U",
        RootClass::VerbIrregular => "VERB_IRREGULAR",
    }
}

fn morph_tag_name(t: MorphTag) -> &'static str {
    match t {
        MorphTag::Negative => "NEGATIVE",
        MorphTag::Passive => "PASSIVE",
        MorphTag::Causative => "CAUSATIVE",
        MorphTag::VectorVerb => "VECTOR_VERB",
        MorphTag::Honorific => "HONORIFIC",
        MorphTag::Obligation => "OBLIGATION",
        MorphTag::VerbEnding => "VERB_ENDING",
        MorphTag::Auxiliary => "AUXILIARY",
        MorphTag::Classifier => "CLASSIFIER",
        MorphTag::Plural => "PLURAL",
        MorphTag::Postposition => "POSTPOSITION",
        MorphTag::Case => "CASE",
        MorphTag::Emphatic => "EMPHATIC",
        MorphTag::Agreement => "AGREEMENT",
        MorphTag::Oblique => "OBLIQUE",
        MorphTag::Ordinal => "ORDINAL",
        MorphTag::DerivationPrefix => "DERIVATION_PREFIX",
        MorphTag::DerivationSuffix => "DERIVATION_SUFFIX",
    }
}

fn verb_tense_name(t: VerbTense) -> &'static str {
    match t {
        VerbTense::Present => "PRESENT",
        VerbTense::HabitualPast => "HABITUAL_PAST",
        VerbTense::Future => "FUTURE",
        VerbTense::Probable => "PROBABLE",
        VerbTense::SimplePast => "SIMPLE_PAST",
        VerbTense::UnknownPast => "UNKNOWN_PAST",
        VerbTense::Imperative => "IMPERATIVE",
        VerbTense::Optative => "OPTATIVE",
        VerbTense::Infinitive => "INFINITIVE",
        VerbTense::PerfectParticiple => "PERFECT_PARTICIPLE",
        VerbTense::ProspectiveParticiple => "PROSPECTIVE_PARTICIPLE",
        VerbTense::ImperfectiveParticiple => "IMPERFECTIVE_PARTICIPLE",
        VerbTense::Converb => "CONVERB",
        VerbTense::Copula => "COPULA",
    }
}

fn person_name(p: Person) -> &'static str {
    match p {
        Person::FirstSingular => "FIRST_SINGULAR",
        Person::FirstPlural => "FIRST_PLURAL",
        Person::Second => "SECOND",
        Person::Third => "THIRD",
        Person::Honorific => "HONORIFIC",
        Person::Unknown => "UNKNOWN",
    }
}

fn finiteness_name(f: Finiteness) -> &'static str {
    match f {
        Finiteness::Finite => "FINITE",
        Finiteness::Weak => "WEAK",
        Finiteness::NonFinite => "NON_FINITE",
    }
}

fn tier_name(t: LexiconTier) -> &'static str {
    match t {
        LexiconTier::Unclassified => "UNCLASSIFIED",
        LexiconTier::Common => "COMMON",
        LexiconTier::Inflected => "INFLECTED",
        LexiconTier::ProperNoun => "PROPER_NOUN",
        LexiconTier::BoundMarker => "BOUND_MARKER",
        LexiconTier::Rare => "RARE",
        LexiconTier::Regional => "REGIONAL",
        LexiconTier::Unverified => "UNVERIFIED",
        LexiconTier::Fragment => "FRAGMENT",
        LexiconTier::Misspelling => "MISSPELLING",
    }
}

fn cand_use_name(u: CandidateUse) -> &'static str {
    match u {
        CandidateUse::Never => "NEVER",
        CandidateUse::ExactOnly => "EXACT_ONLY",
        CandidateUse::Penalized => "PENALIZED",
        CandidateUse::Normal => "NORMAL",
    }
}

fn support_name(s: WordSupport) -> &'static str {
    match s {
        WordSupport::None => "NONE",
        WordSupport::Inflected => "INFLECTED",
        WordSupport::Headword => "HEADWORD",
    }
}

fn spelling_conf_name(c: SpellingConfidence) -> &'static str {
    match c {
        SpellingConfidence::Unrecognised => "UNRECOGNISED",
        SpellingConfidence::Weak => "WEAK",
        SpellingConfidence::Recognised => "RECOGNISED",
    }
}

fn pwk_name(k: PreviousWordKind) -> &'static str {
    match k {
        PreviousWordKind::Number => "NUMBER",
        PreviousWordKind::Marked => "MARKED",
        PreviousWordKind::Verb => "VERB",
        PreviousWordKind::Other => "OTHER",
    }
}

fn lemma_class_from_name(s: &str) -> LemmaClass {
    match s {
        "VERB" => LemmaClass::Verb,
        "VERB_KEEPS_VOWEL" => LemmaClass::VerbKeepsVowel,
        "NOUN" => LemmaClass::Noun,
        "PROPER_NOUN" => LemmaClass::ProperNoun,
        "ADJECTIVE" => LemmaClass::Adjective,
        "PRONOUN" => LemmaClass::Pronoun,
        "NUMERAL" => LemmaClass::Numeral,
        "INDECLINABLE" => LemmaClass::Indeclinable,
        other => panic!("unknown LemmaClass: {other}"),
    }
}

fn refusal_name(r: GeneratorRefusal) -> &'static str {
    match r {
        GeneratorRefusal::Malformed => "MALFORMED",
        GeneratorRefusal::Marker => "MARKER",
        GeneratorRefusal::Inflected => "INFLECTED",
        GeneratorRefusal::FinalHalanta => "FINAL_HALANTA",
        GeneratorRefusal::NotAnInfinitive => "NOT_AN_INFINITIVE",
        GeneratorRefusal::AmbiguousStem => "AMBIGUOUS_STEM",
        GeneratorRefusal::UnknownPronoun => "UNKNOWN_PRONOUN",
    }
}

fn fmt_verb_features(v: &VerbFeatures) -> String {
    format!(
        "{}:{}:{}:{}:{}:{}",
        verb_tense_name(v.tense),
        person_name(v.person),
        finiteness_name(v.finiteness),
        v.is_negative,
        v.is_imperative,
        v.is_feminine
    )
}

fn fmt_analysis(a: Option<&MorphAnalysis>) -> String {
    let Some(a) = a else {
        return String::from("<NONE>");
    };
    let morphs: Vec<String> = a
        .morphs
        .iter()
        .map(|m| format!("{}/{}", esc(&m.surface), morph_tag_name(m.tag)))
        .collect();
    let verb = a
        .verb
        .as_ref()
        .map(fmt_verb_features)
        .unwrap_or_else(|| String::from("-"));
    let part = a
        .participle
        .as_ref()
        .map(fmt_verb_features)
        .unwrap_or_else(|| String::from("-"));
    format!(
        "{}@{}@{}@{}@{}@{}@{}",
        esc(&a.root),
        root_class_name(a.root_class),
        spelling_name(a.spelling),
        fmt_d(a.confidence),
        morphs.join(","),
        verb,
        part
    )
}

fn fmt_recognition(rec: &RichWordRecognition, lex: &dyn NepaliLexiconStore) -> String {
    let features = [
        LexiconFeature::Transliteration,
        LexiconFeature::WordCompletion,
        LexiconFeature::Autocorrection,
        LexiconFeature::NextWordPrediction,
    ];
    let tiers: Vec<&str> = features
        .iter()
        .map(|&f| {
            rec.eligibility(lex, f, false)
                .map(|e| cand_use_name(e.candidate_use))
                .unwrap_or("-")
        })
        .collect();
    format!(
        "{}|{}|{}|{}|{}|{}|{}|{}|{}|{}|{}|{}",
        esc(&rec.word),
        if rec.is_listed { "1" } else { "0" },
        if rec.is_personal { "1" } else { "0" },
        if rec.is_form() { "1" } else { "0" },
        if rec.is_weak_form() { "1" } else { "0" },
        rec.flags,
        rec.weight,
        rec.root()
            .map(esc)
            .unwrap_or_else(|| String::from("<NONE>")),
        rec.tier().map(tier_name).unwrap_or("<NONE>"),
        fmt_analysis(rec.analysis.as_ref()),
        fmt_analysis(rec.weak_analysis.as_ref()),
        tiers.join(",")
    )
}

fn fmt_choice(c: Option<&RomanizedChoice>) -> String {
    let Some(c) = c else {
        return String::from("<NONE>");
    };
    format!(
        "{}:{}:{}:{}:{}",
        esc(&c.target_word),
        c.is_verbatim,
        c.evidence,
        c.lead,
        fmt_d(c.strength)
    )
}

fn fmt_score_vec(items: &[(String, f64)]) -> String {
    items
        .iter()
        .map(|(k, v)| format!("{}:{}", esc(k), fmt_d(*v)))
        .collect::<Vec<_>>()
        .join(",")
}

/// Compare candidate lists (`text:conf:autoCommit:verbatim` separated by `;`) with strict float check.
fn compare_candidates(
    got: &[Candidate],
    expected_str: &str,
    ulp_hits: &mut FloatAudit,
) -> Result<(), String> {
    let exp_items: Vec<&str> = if expected_str.is_empty() {
        Vec::new()
    } else {
        expected_str.split(';').collect()
    };
    if got.len() != exp_items.len() {
        let got_str = got
            .iter()
            .map(|c| {
                format!(
                    "{}:{}:{}:{}",
                    esc(&c.text),
                    fmt_d(c.confidence),
                    c.is_auto_commit,
                    c.is_verbatim
                )
            })
            .collect::<Vec<_>>()
            .join(";");
        return Err(format!(
            "len got={} exp={} | got=[{got_str}] exp=[{expected_str}]",
            got.len(),
            exp_items.len()
        ));
    }
    for (i, (c, exp)) in got.iter().zip(exp_items.iter()).enumerate() {
        let parts: Vec<&str> = exp.split(':').collect();
        if parts.len() != 4 {
            return Err(format!("malformed candidate spec: {exp}"));
        }
        let exp_text = unesc(parts[0]);
        let exp_conf = parse_d(parts[1]);
        let exp_ac = parts[2] == "true";
        let exp_verb = parts[3] == "true";
        if c.text != exp_text
            || c.is_auto_commit != exp_ac
            || c.is_verbatim != exp_verb
            || !floats_equal_strict(c.confidence, exp_conf, ulp_hits)
        {
            return Err(format!(
                "cand[{i}] got=({}, {:.12}, {}, {}) exp=({}, {}, {}, {})",
                c.text,
                c.confidence,
                c.is_auto_commit,
                c.is_verbatim,
                exp_text,
                parts[1],
                exp_ac,
                exp_verb
            ));
        }
    }
    Ok(())
}

fn compare_scored_pairs(
    got: &[(String, f64)],
    expected_str: &str,
    ulp_hits: &mut FloatAudit,
) -> Result<(), String> {
    let exp_items: Vec<&str> = if expected_str.is_empty() {
        Vec::new()
    } else {
        expected_str.split(';').collect()
    };
    if got.len() != exp_items.len() {
        let got_s = got
            .iter()
            .map(|(w, s)| format!("{}:{}", esc(w), fmt_d(*s)))
            .collect::<Vec<_>>()
            .join(";");
        return Err(format!(
            "len got={} exp={} | got=[{got_s}] exp=[{expected_str}]",
            got.len(),
            exp_items.len()
        ));
    }
    for (i, ((gw, gs), exp)) in got.iter().zip(exp_items.iter()).enumerate() {
        let parts: Vec<&str> = exp.split(':').collect();
        let ew = unesc(parts[0]);
        let es = parse_d(parts[1]);
        if gw != &ew || !floats_equal_strict(*gs, es, ulp_hits) {
            return Err(format!(
                "pair[{i}] got=({gw}, {gs:.12}) exp=({ew}, {})",
                parts[1]
            ));
        }
    }
    Ok(())
}

fn compare_score_map_csv(
    got: &[(String, f64)],
    expected_str: &str,
    ulp_hits: &mut FloatAudit,
) -> Result<(), String> {
    let exp_items: Vec<&str> = if expected_str.is_empty() {
        Vec::new()
    } else {
        expected_str.split(',').collect()
    };
    if got.len() != exp_items.len() {
        return Err(format!(
            "len got={} exp={} | got=[{}] exp=[{expected_str}]",
            got.len(),
            exp_items.len(),
            fmt_score_vec(got)
        ));
    }
    for (i, ((gw, gs), exp)) in got.iter().zip(exp_items.iter()).enumerate() {
        let parts: Vec<&str> = exp.split(':').collect();
        let ew = unesc(parts[0]);
        let es = parse_d(parts[1]);
        if gw != &ew || !floats_equal_strict(*gs, es, ulp_hits) {
            return Err(format!(
                "score[{i}] got=({gw}, {gs:.12}) exp=({ew}, {})",
                parts[1]
            ));
        }
    }
    Ok(())
}

fn compare_analysis_str(
    got: Option<&MorphAnalysis>,
    expected_str: &str,
    ulp_hits: &mut FloatAudit,
) -> Result<(), String> {
    if expected_str == "<NONE>" {
        return if got.is_none() {
            Ok(())
        } else {
            Err(format!("got={} exp=<NONE>", fmt_analysis(got)))
        };
    }
    let Some(a) = got else {
        return Err(format!("got=<NONE> exp={expected_str}"));
    };
    let parts: Vec<&str> = expected_str.split('@').collect();
    if parts.len() != 7 {
        return Err(format!("bad analysis spec: {expected_str}"));
    }
    let got_morphs = a
        .morphs
        .iter()
        .map(|m| format!("{}/{}", esc(&m.surface), morph_tag_name(m.tag)))
        .collect::<Vec<_>>()
        .join(",");
    let got_verb = a
        .verb
        .as_ref()
        .map(fmt_verb_features)
        .unwrap_or_else(|| String::from("-"));
    let got_part = a
        .participle
        .as_ref()
        .map(fmt_verb_features)
        .unwrap_or_else(|| String::from("-"));
    let exp_conf = parse_d(parts[3]);
    if esc(&a.root) != parts[0]
        || root_class_name(a.root_class) != parts[1]
        || spelling_name(a.spelling) != parts[2]
        || !floats_equal_strict(a.confidence, exp_conf, ulp_hits)
        || got_morphs != parts[4]
        || got_verb != parts[5]
        || got_part != parts[6]
    {
        return Err(format!("got={} exp={expected_str}", fmt_analysis(Some(a))));
    }
    Ok(())
}

fn compare_recognition_str(
    got: &RichWordRecognition,
    lex: &dyn NepaliLexiconStore,
    expected_str: &str,
    ulp_hits: &mut FloatAudit,
) -> Result<(), String> {
    let parts: Vec<&str> = expected_str.split('|').collect();
    if parts.len() != 12 {
        return Err(format!("bad recognition spec: {expected_str}"));
    }
    let features = [
        LexiconFeature::Transliteration,
        LexiconFeature::WordCompletion,
        LexiconFeature::Autocorrection,
        LexiconFeature::NextWordPrediction,
    ];
    let got_tiers: String = features
        .iter()
        .map(|&f| {
            got.eligibility(lex, f, false)
                .map(|e| cand_use_name(e.candidate_use))
                .unwrap_or("-")
        })
        .collect::<Vec<_>>()
        .join(",");
    let got_root = got
        .root()
        .map(esc)
        .unwrap_or_else(|| String::from("<NONE>"));
    let got_tier = got.tier().map(tier_name).unwrap_or("<NONE>");
    if esc(&got.word) != parts[0]
        || (if got.is_listed { "1" } else { "0" }) != parts[1]
        || (if got.is_personal { "1" } else { "0" }) != parts[2]
        || (if got.is_form() { "1" } else { "0" }) != parts[3]
        || (if got.is_weak_form() { "1" } else { "0" }) != parts[4]
        || got.flags.to_string() != parts[5]
        || got.weight.to_string() != parts[6]
        || got_root != parts[7]
        || got_tier != parts[8]
        || got_tiers != parts[11]
    {
        return Err(format!(
            "got={} exp={expected_str}",
            fmt_recognition(got, lex)
        ));
    }
    compare_analysis_str(got.analysis.as_ref(), parts[9], ulp_hits)?;
    compare_analysis_str(got.weak_analysis.as_ref(), parts[10], ulp_hits)?;
    Ok(())
}

/// Runs the deterministic overlay script identical to `IntelligenceParityDump.emitOverlayScript`.
fn build_overlay_script_results() -> HashMap<String, String> {
    let mut out = HashMap::new();
    let ov = UserLexiconOverlay::new();
    let snap = |ov: &UserLexiconOverlay, out: &mut HashMap<String, String>, step: &str| {
        let s = ov.snapshot();
        let summary = format!(
            "w={},st={},sc={},bl={},rp={},rj={},bg={},us={},act={},hpw={}",
            s.all_personal_words().len(),
            s.staged_word_list().len(),
            s.all_shortcuts().len(),
            s.blocked_words().len(),
            s.roman_preference_list().len(),
            s.rejection_list().len(),
            s.user_bigram_list().len(),
            s.user_word_usage_list().len(),
            s.has_active_data(),
            !s.all_personal_words().is_empty(),
        );
        out.insert(step.to_owned(), summary);
    };

    snap(&ov, &mut out, "00_init");

    let c1 = ov.record_confirmed_word("सिटौला", false, false, 100, false, None);
    let c2 = ov.record_confirmed_word("सिटौला", false, false, 100, false, None);
    let c3 = ov.record_confirmed_word("सिटौला", false, false, 101, false, None);
    let c4 = ov.record_confirmed_word("सिटौला", false, false, 102, false, None);
    out.insert(
        "01_confirm_sitaula".to_owned(),
        format!("{c1},{c2},{c3},{c4}"),
    );

    let e1 = ov.record_confirmed_word("पुल्चोक", true, false, 100, false, None);
    let e2 = ov.record_confirmed_word("पुल्चोक", true, false, 100, false, None);
    out.insert("02_explicit_pulchowk".to_owned(), format!("{e1},{e2}"));

    let k1 = ov.record_confirmed_word("नेपाल", false, true, 100, false, None);
    let bad = ov.record_confirmed_word("user@test.com", true, false, 100, false, None);
    out.insert("03_known_and_sensitive".to_owned(), format!("{k1},{bad}"));

    let rb1 = ov.record_confirmed_word("पाटनढोका", false, false, 100, false, None);
    let rb2 = ov.rollback_word_confirmation("पाटनढोका", false, false);
    let rb3 = ov.rollback_word_confirmation("पाटनढोका", false, false);
    let rb4 = ov.rollback_word_confirmation("पुल्चोक", true, false);
    out.insert("04_rollback".to_owned(), format!("{rb1},{rb2},{rb3},{rb4}"));
    snap(&ov, &mut out, "04_after_rollback");

    ov.add_word("अक्षरकीबोर्ड", 700, Some("ne-NP"));
    ov.add_word("अक्षरनेपाल", 500, Some("ne-NP"));
    ov.add_word("aksharApp", 400, Some("en-US"));
    ov.add_word("बदनाम", 300, Some("ne-NP"));
    ov.block_word("बदनाम");
    ov.block_word("असफल");
    ov.unblock_word("असफल");
    ov.add_shortcut("धन्य", "धन्यवाद");
    ov.add_shortcut("नम", "नमस्कार");
    ov.remove_shortcut("नम");
    ov.remove_word("aksharApp");
    snap(&ov, &mut out, "05_explicit_and_block");

    ov.record_romanized_preference("k", "के", false, 100, false);
    ov.record_romanized_preference("k", "के", false, 101, false);
    ov.record_romanized_preference("k", "को", false, 100, false);
    ov.record_romanized_preference("ma", "म", false, 100, false);
    ov.record_romanized_preference("ma", "मा", false, 100, false);
    ov.record_romanized_preference("ma", "मा", false, 100, false);
    ov.record_romanized_preference("ok", "ok", false, 100, false);
    ov.record_romanized_preference("ok", "ok", false, 100, false);
    ov.refresh_romanized_preference_recency("k", "को", 105, false);
    ov.record_romanized_preference_rejection("ma", "मा", 106, false);

    let s = ov.snapshot();
    let choice_k = s.romanized_choice("k");
    let choice_ma = s.romanized_choice("ma");
    let choice_ok = s.romanized_choice("ok");
    out.insert(
        "06_roman_choices".to_owned(),
        format!(
            "{}|{}|{}|{}|{}|{}|{}",
            fmt_choice(choice_k.as_ref()),
            fmt_choice(choice_ma.as_ref()),
            fmt_choice(choice_ok.as_ref()),
            s.prefers_verbatim_roman("ok"),
            s.prefers_nepali_roman("k"),
            fmt_d(s.romanized_preference_boost("k", "के")),
            fmt_d(s.romanized_preference_boost("k", "को")),
        ),
    );

    let mut scores1 = vec![
        ("के".to_owned(), 1.0),
        ("को".to_owned(), 1.2),
        ("कि".to_owned(), 0.5),
    ];
    s.apply_romanized_choice_scaled("k", &mut scores1, 1.0);
    let mut scores2 = vec![
        ("के".to_owned(), 1.0),
        ("को".to_owned(), 1.2),
        ("कि".to_owned(), 0.5),
    ];
    s.apply_romanized_choice_scaled("k", &mut scores2, 0.5);
    ov.record_romanized_preference("t", "त", false, 100, false);
    ov.record_committed_word("त", false);
    let s_t = ov.snapshot();
    let mut scores3 = vec![
        ("त".to_owned(), 1.05),
        ("ता".to_owned(), 1.04),
        ("ति".to_owned(), 0.8),
    ];
    s_t.apply_romanized_choice_scaled("t", &mut scores3, 1.0);
    out.insert(
        "07_apply_choice".to_owned(),
        format!(
            "{}||{}||{}",
            fmt_score_vec(&scores1),
            fmt_score_vec(&scores2),
            fmt_score_vec(&scores3)
        ),
    );

    let rj1 = ov.record_rejection("नमते", "नमस्ते", false);
    let rj2 = ov.record_rejection("नमते", "नमस्ते", false);
    let rj_priv = ov.record_rejection("नमते", "नमस्कार", true);
    ov.record_committed_bigram("मेरो", "सिटौला", false);
    ov.record_committed_bigram("मेरो", "सिटौला", false);
    ov.record_committed_bigram("मेरो", "अक्षरकीबोर्ड", false);
    ov.record_committed_bigram("मेरो", "बदनाम", false);
    ov.record_committed_word("सिटौला", false);
    ov.record_committed_word("सिटौला", false);
    ov.record_committed_word("सिटौला", false);
    let s2 = ov.snapshot();
    let next_words = s2
        .user_next_words("मेरो", 5)
        .into_iter()
        .map(|(w, wt)| format!("{}:{wt}", esc(&w)))
        .collect::<Vec<_>>()
        .join(",");
    let pref_words = s2
        .personal_words_with_prefix("अक्ष", 10)
        .into_iter()
        .map(|p| format!("{}:{}:{}", esc(&p.word), p.frequency, p.is_explicit))
        .collect::<Vec<_>>()
        .join(",");
    let rom_match = s2
        .personal_words_matching_roman("sitaula")
        .into_iter()
        .map(|(p, q)| format!("{}:{}", esc(&p.word), fmt_d(q)))
        .collect::<Vec<_>>()
        .join(",");
    let rom_pref = s2
        .personal_words_with_roman_prefix("aksh", 10)
        .into_iter()
        .map(|p| format!("{}:{}", esc(&p.word), p.frequency))
        .collect::<Vec<_>>()
        .join(",");
    out.insert(
        "08_queries".to_owned(),
        format!(
            "{rj1},{rj2},{rj_priv}|{}|{}|{}|{}|{next_words}|{pref_words}|{rom_match}|{rom_pref}|{}|{}",
            s2.rejection_count("नमते", "नमस्ते"),
            s2.is_correction_suppressed("नमते", "नमस्ते"),
            s2.user_bigram_weight("मेरो", "सिटौला"),
            fmt_d(s2.word_usage_boost("सिटौला")),
            esc(s2.expansion_for("धन्य").as_deref().unwrap_or("")),
            s2.is_blocked("बदनाम"),
        ),
    );

    let learned_tsv1 = ov.export_learned_state_tsv(true);
    let ov_reload1 = UserLexiconOverlay::new();
    let imp1 = ov_reload1.import_learned_state_tsv(&learned_tsv1);
    let learned_tsv2 = ov_reload1.export_learned_state_tsv(true);
    out.insert(
        "09_learned_tsv".to_owned(),
        format!("{imp1}\t{}\t{}", esc(&learned_tsv1), esc(&learned_tsv2)),
    );

    let user_tsv1 = ov.export_to_tsv();
    let ov_reload2 = UserLexiconOverlay::new();
    let imp2 = ov_reload2.import_from_tsv(&user_tsv1, true);
    let user_tsv2 = ov_reload2.export_to_tsv();
    out.insert(
        "10_user_tsv".to_owned(),
        format!("{imp2}\t{}\t{}", esc(&user_tsv1), esc(&user_tsv2)),
    );

    let dec1 = ov.apply_decay(135);
    let dec2 = ov.apply_decay(250);
    let ev1 = ov.evict_learned_over_cap(250, 1, 1, 2);
    let learned_after_decay = ov.export_learned_state_tsv(true);
    out.insert(
        "11_decay_evict".to_owned(),
        format!("{dec1},{dec2},{ev1}\t{}", esc(&learned_after_decay)),
    );
    snap(&ov, &mut out, "11_after_decay");

    ov.clear_learned_history();
    snap(&ov, &mut out, "12_after_clear_learned");
    out.insert(
        "12_after_clear_learned_tsv".to_owned(),
        esc(&ov.export_to_tsv()),
    );

    let ov_cap = UserLexiconOverlay::new();
    for i in 0..520 {
        ov_cap.record_rejection(&format!("raw{i}"), &format!("tgt{i}"), false);
    }
    let sc = ov_cap.snapshot();
    out.insert(
        "13_rejection_cap".to_owned(),
        format!(
            "{},{},{},{},{}",
            sc.rejection_list().len(),
            sc.rejection_count("raw0", "tgt0"),
            sc.rejection_count("raw19", "tgt19"),
            sc.rejection_count("raw20", "tgt20"),
            sc.rejection_count("raw519", "tgt519"),
        ),
    );
    out
}

fn build_akcc_tables() -> (
    Vec<u8>,
    RomanContextClassTable,
    Vec<u8>,
    RomanContextClassTable,
) {
    let single_words = [
        "घर",
        "मन",
        "राम्रो",
        "बजे",
        "रुपैयाँ",
        "जना",
        "वटा",
        "वर्ष",
        "दिन",
        "महिना",
        "काम",
        "नेपाल",
        "मानिस",
        "गर्छ",
        "छ",
        "छु",
        "छन्",
        "थियो",
        "हुन्छ",
        "पर्छ",
        "किताब",
        "पानी",
        "खाना",
        "देश",
        "सरकार",
        "स्कुल",
        "काठमाडौँ",
        "नमस्ते",
        "गर्\u{200D}यो",
    ];
    let mut single_rows: HashMap<String, [f64; PreviousWordKind::COUNT]> = HashMap::new();
    for (wi, &word) in single_words.iter().enumerate() {
        let mut row = [0.0f64; PreviousWordKind::COUNT];
        for (k, slot) in row.iter_mut().enumerate() {
            let raw = (((wi * 13 + k * 7) % 41) as i32 - 20) as f64 * 0.25
                + if (wi + k) % 5 == 0 { 0.03125 } else { 0.0 };
            *slot = if wi == 0 && k == 0 {
                12.0
            } else if wi == 1 && k == 1 {
                -12.0
            } else {
                raw
            };
        }
        single_rows.insert(word.to_owned(), row);
    }
    let single_bytes = RomanContextClassTable::write(&single_rows, None);
    let single_table = RomanContextClassTable::load(&single_bytes).expect("load single AKCC");

    let pair_specs: &[(&str, &str, f64)] = &[
        ("मेरो", "घर", 2.5),
        ("मेरो", "नाम", 3.125),
        ("मेरो", "देश", -1.25),
        ("नेपाल", "सरकार", 4.0),
        ("नेपाल", "राष्ट्र", 1.75),
        ("<num>", "बजे", 3.5),
        ("<num>", "रुपैयाँ", 2.875),
        ("<num>", "जना", 2.25),
        ("म", "छु", 2.0),
        ("म", "गर्छु", 1.5),
        ("आज", "दिन", 0.5),
        ("राम्रो", "मानिस", -0.53125),
        ("हाम्रो", "नेपाल", 9.5),
        ("तिमी", "घर", -9.5),
    ];
    let mut pair_rows: HashMap<(String, String), f64> = HashMap::new();
    for &(p, w, v) in pair_specs {
        pair_rows.insert((p.to_owned(), w.to_owned()), v);
    }
    let pair_bytes = RomanContextClassTable::write_pairs(&pair_rows, None);
    let pair_table = RomanContextClassTable::load(&pair_bytes).expect("load pair AKCC");
    (single_bytes, single_table, pair_bytes, pair_table)
}

#[derive(Default)]
struct TagStats {
    compared: usize,
    equal: usize,
    different: usize,
    first_diffs: Vec<String>,
}

fn run_parity_file(path: &Path, label: &str) {
    let (lex, lm) = load_assets();
    let lex_ref: &dyn NepaliLexiconStore = lex.as_ref();
    let lm_ref: &dyn LanguageModelStore = lm.as_ref();
    let shared_ov = build_shared_overlay();
    let shared_ov_snap = shared_ov.snapshot();
    let shared_ov_view: &dyn OverlayView = shared_ov_snap.as_ref();

    let morph = NepaliMorphology::new();
    let ac = NepaliAutocorrectEngine::new();
    let pred = NepaliWordPredictor::new();

    let ov_script_results = build_overlay_script_results();
    let (single_bytes, single_table, pair_bytes, pair_table) = build_akcc_tables();

    let mut curated_map: HashMap<&'static str, Vec<String>> = HashMap::new();
    for (k, v) in [
        ("ghar", "घर"),
        ("nepal", "नेपाल"),
        ("gar", "गर्"),
        ("bajar", "बजार"),
        ("manis", "मानिस"),
        ("ramro", "राम्रो"),
        ("kitab", "किताब"),
        ("kathmandu", "काठमाडौँ"),
        ("school", "स्कुल"),
        ("messi", "मेस्सी"),
    ] {
        curated_map.insert(k, vec![v.to_owned()]);
    }

    let rule_configs = [
        RomanContextConfig::default(),
        RomanContextConfig {
            weight: 0.45,
            cap: 2.0,
            kinds: [true; PreviousWordKind::COUNT],
            number_follower_boost: 0.8,
            pair_weight: 0.6,
            pair_cap: 2.5,
        },
        RomanContextConfig {
            weight: 0.3,
            cap: 1.5,
            kinds: [true, true, true, false],
            number_follower_boost: 0.5,
            pair_weight: 0.0,
            pair_cap: 1.0,
        },
    ];

    let file = File::open(path).unwrap_or_else(|e| panic!("open {}: {e}", path.display()));
    let reader = BufReader::new(file);

    let mut stats: BTreeMap<String, TagStats> = BTreeMap::new();
    let mut ulp_hits = FloatAudit::default();

    let mut record = |tag: &str, line_no: usize, res: Result<(), String>| {
        let st = stats.entry(tag.to_owned()).or_default();
        st.compared += 1;
        match res {
            Ok(()) => st.equal += 1,
            Err(msg) => {
                st.different += 1;
                if st.first_diffs.len() < 5 {
                    st.first_diffs.push(format!("L{line_no}: {msg}"));
                }
            }
        }
    };

    for (idx, line_res) in reader.lines().enumerate() {
        let line_no = idx + 1;
        let line = line_res.expect("read line");
        if line.is_empty() {
            continue;
        }
        let cols: Vec<&str> = line.split('\t').collect();
        let tag = cols[0];
        match tag {
            "NORM" => {
                let inp = unesc(cols[1]);
                let g_disp = PersonalizationNormalizer::normalize_display(&inp);
                let g_key = PersonalizationNormalizer::lookup_key(&inp);
                let g_rom = PersonalizationNormalizer::roman_input_key(&inp);
                let g_strip = PersonalizationNormalizer::strip_orphan_joiners(&inp);
                let ok = g_disp.as_ref() == unesc(cols[2])
                    && g_key.as_ref() == unesc(cols[3])
                    && g_rom.as_ref() == unesc(cols[4])
                    && g_strip == unesc(cols[5]);
                let res = if ok {
                    Ok(())
                } else {
                    Err(format!(
                        "inp={:?} got=({:?},{:?},{:?},{:?}) exp=({:?},{:?},{:?},{:?})",
                        inp,
                        g_disp,
                        g_key,
                        g_rom,
                        g_strip,
                        unesc(cols[2]),
                        unesc(cols[3]),
                        unesc(cols[4]),
                        unesc(cols[5])
                    ))
                };
                record(tag, line_no, res);
            }
            "SENS" => {
                let tok = unesc(cols[1]);
                let exp = cols[2] == "true";
                let got = SensitiveTokenFilter::is_learnable(&tok);
                let res = if got == exp {
                    Ok(())
                } else {
                    Err(format!("tok={tok:?} got={got} exp={exp}"))
                };
                record(tag, line_no, res);
            }
            "OV_STEP" => {
                let step = cols[1];
                let exp_rest = cols[2..].join("\t");
                let res = match ov_script_results.get(step) {
                    Some(got) if got == &exp_rest => Ok(()),
                    Some(got) if step == "06_roman_choices" || step == "08_queries" => {
                        let gp: Vec<&str> = got.split('|').collect();
                        let ep: Vec<&str> = exp_rest.split('|').collect();
                        if gp.len() != ep.len() {
                            Err(format!("step={step}\n  got={got}\n  exp={exp_rest}"))
                        } else {
                            let mut mismatch = None;
                            for (i, (g, e)) in gp.iter().zip(ep.iter()).enumerate() {
                                if g == e {
                                    continue;
                                }
                                let (gf, ef) = (parse_d(g), parse_d(e));
                                if !gf.is_nan()
                                    && !ef.is_nan()
                                    && floats_equal_strict(gf, ef, &mut ulp_hits)
                                {
                                    continue;
                                }
                                mismatch = Some(format!("step={step} field[{i}] got={g} exp={e}"));
                                break;
                            }
                            match mismatch {
                                None => Ok(()),
                                Some(err) => Err(err),
                            }
                        }
                    }
                    Some(got) if step == "07_apply_choice" => {
                        let gparts: Vec<&str> = got.split("||").collect();
                        let eparts: Vec<&str> = exp_rest.split("||").collect();
                        if gparts.len() != eparts.len() {
                            Err(format!("step={step}\n  got={got}\n  exp={exp_rest}"))
                        } else {
                            let mut r = Ok(());
                            for (gs, es) in gparts.iter().zip(eparts.iter()) {
                                let gv: Vec<(String, f64)> = gs
                                    .split(',')
                                    .filter(|x| !x.is_empty())
                                    .map(|x| {
                                        let p: Vec<&str> = x.split(':').collect();
                                        (unesc(p[0]), parse_d(p[1]))
                                    })
                                    .collect();
                                if let Err(e) = compare_score_map_csv(&gv, es, &mut ulp_hits) {
                                    r = Err(format!("step={step}: {e}"));
                                    break;
                                }
                            }
                            r
                        }
                    }
                    Some(got) => Err(format!("step={step}\n  got={got}\n  exp={exp_rest}")),
                    None => Err(format!("missing step={step}")),
                };
                record(tag, line_no, res);
            }
            "MORPH_REC" => {
                let word = unesc(cols[1]);
                let ov = if cols[2] == "1" {
                    Some(shared_ov_view)
                } else {
                    None
                };
                let weak_roots = cols[3] == "1";
                let analyse_listed = cols[4] == "1";
                let got = morph.recognise_rich(&word, lex_ref, ov, weak_roots, analyse_listed);
                let res =
                    compare_recognition_str(&got, lex_ref, cols[5], &mut ulp_hits).map_err(|e| {
                        format!(
                            "word={word:?} ov={} wr={weak_roots} al={analyse_listed}: {e}",
                            cols[2]
                        )
                    });
                record(tag, line_no, res);
            }
            "MORPH_STD" => {
                let word = unesc(cols[1]);
                let ov = if cols[2] == "1" {
                    Some(shared_ov_view)
                } else {
                    None
                };
                let exp = opt_str(cols[3]);
                let got = NepaliMorphology::standard_form(&word, lex_ref, ov);
                let res = if got == exp {
                    Ok(())
                } else {
                    Err(format!(
                        "word={word:?} ov={} got={got:?} exp={exp:?}",
                        cols[2]
                    ))
                };
                record(tag, line_no, res);
            }
            "MORPH_GUESS" => {
                let word = unesc(cols[1]);
                let any_suffix = cols[2] == "1";
                let got = NepaliMorphology::guess_root(&word, lex_ref, any_suffix);
                let res = compare_analysis_str(got.as_ref(), cols[3], &mut ulp_hits)
                    .map_err(|e| format!("word={word:?} any={any_suffix}: {e}"));
                record(tag, line_no, res);
            }
            "MORPH_CLASS" => {
                let word = unesc(cols[1]);
                let exp = cols[2];
                let got = NepaliMorphology::class_of(&word, lex_ref)
                    .map(root_class_name)
                    .unwrap_or("<NONE>");
                let res = if got == exp {
                    Ok(())
                } else {
                    Err(format!("word={word:?} got={got} exp={exp}"))
                };
                record(tag, line_no, res);
            }
            "MORPH_GEN" => {
                let root = unesc(cols[1]);
                let max_rarity: u8 = cols[2].parse().unwrap();
                let forms = NepaliMorphology::generate(&root, lex_ref, max_rarity);
                let got = forms
                    .iter()
                    .map(|f| {
                        let ms = f
                            .morphs
                            .iter()
                            .map(|m| format!("{}/{}", esc(&m.surface), morph_tag_name(m.tag)))
                            .collect::<Vec<_>>()
                            .join(",");
                        format!("{}:{}:{ms}", esc(&f.surface), f.rarity)
                    })
                    .collect::<Vec<_>>()
                    .join(";");
                let exp = cols.get(3).copied().unwrap_or("");
                let res = if got == exp {
                    Ok(())
                } else {
                    Err(format!(
                        "root={root:?} mr={max_rarity} got_len={} exp_len={}",
                        got.len(),
                        exp.len()
                    ))
                };
                record(tag, line_no, res);
            }
            "FORM_GEN" => {
                let lemma = unesc(cols[1]);
                let lcls = lemma_class_from_name(cols[2]);
                let max_rarity: u8 = cols[3].parse().unwrap();
                let variants = cols[4] == "1";
                let with_attested = cols[5] == "1";
                let exp_ref = cols[6];
                let exp_emitted = cols.get(7).copied().unwrap_or("");
                let exp_withheld = cols.get(8).copied().unwrap_or("");

                let mut emitted: Vec<String> = Vec::new();
                let mut withheld: Vec<String> = Vec::new();
                let attested_fn = |s: &str| lex_ref.contains(s);
                let mut withheld_sink = |surf: &str, cell: &FormCell| {
                    withheld.push(format!(
                        "{}:{}:{}:{}",
                        esc(surf),
                        cell.label,
                        spelling_name(cell.spelling),
                        cell.rarity
                    ));
                };
                let mut opts = GeneratorOptions {
                    max_rarity,
                    variants,
                    attested: if with_attested {
                        Some(&attested_fn)
                    } else {
                        None
                    },
                    withheld: if with_attested {
                        Some(&mut withheld_sink)
                    } else {
                        None
                    },
                };
                let refusal =
                    NepaliFormGenerator::forms(&lemma, lcls, &mut opts, &mut |surf, cell| {
                        emitted.push(format!(
                            "{}:{}:{}:{}",
                            esc(surf),
                            cell.label,
                            spelling_name(cell.spelling),
                            cell.rarity
                        ));
                    });
                let got_ref = refusal.map(refusal_name).unwrap_or("<OK>");
                let got_em = emitted.join(";");
                let got_wh = withheld.join(";");
                let res = if got_ref == exp_ref && got_em == exp_emitted && got_wh == exp_withheld {
                    Ok(())
                } else {
                    Err(format!(
                        "lemma={lemma:?} cls={} ref=({got_ref}/{exp_ref}) em_len=({}/{}) wh_len=({}/{})",
                        cols[2],
                        got_em.len(),
                        exp_emitted.len(),
                        got_wh.len(),
                        exp_withheld.len()
                    ))
                };
                record(tag, line_no, res);
            }
            "VFORM" => {
                let word = unesc(cols[1]);
                let exp_a = cols[2];
                let exp_fin = cols[3] == "true";
                let stem = unesc(cols[4]);
                let exp_inf = opt_str(cols[5]);
                let got_a = NepaliVerbForms::analyze(&word, lex_ref);
                let got_a_str = got_a
                    .as_ref()
                    .map(|a| {
                        format!(
                            "{}|{}|{}|{}|{}",
                            esc(&a.infinitive),
                            finiteness_name(a.finiteness),
                            person_name(a.person),
                            a.is_imperative,
                            a.is_negative
                        )
                    })
                    .unwrap_or_else(|| String::from("<NONE>"));
                let got_fin = NepaliVerbForms::is_finite(&word, lex_ref);
                let got_inf = NepaliVerbForms::infinitive_of_stem(&stem, lex_ref);
                let res = if got_a_str == exp_a && got_fin == exp_fin && got_inf == exp_inf {
                    Ok(())
                } else {
                    Err(format!(
                        "word={word:?} a=({got_a_str}/{exp_a}) fin=({got_fin}/{exp_fin}) stem={stem:?} inf=({got_inf:?}/{exp_inf:?})"
                    ))
                };
                record(tag, line_no, res);
            }
            "WFORM" => {
                let word = unesc(cols[1]);
                let ov = if cols[2] == "1" {
                    Some(shared_ov_view)
                } else {
                    None
                };
                let info = NepaliWordForms::describe(&word, lex_ref, &morph, ov);
                let known = NepaliWordForms::is_known(&word, lex_ref, &morph, ov);
                let core = NepaliWordForms::is_core_word(&word, lex_ref, &morph, ov);
                let lk = NepaliWordForms::lookup_key(&word);
                let is_num = NepaliWordForms::is_number(&word);
                let bl = NepaliWordForms::base_letters(&word);
                let is_deva = NepaliWordForms::is_devanagari_word(&word);
                let got_v = info
                    .verb
                    .as_ref()
                    .map(|v| {
                        format!(
                            "{}:{}:{}:{}:{}",
                            esc(&v.infinitive),
                            finiteness_name(v.finiteness),
                            person_name(v.person),
                            v.is_imperative,
                            v.is_negative
                        )
                    })
                    .unwrap_or_else(|| String::from("<NONE>"));
                let got_row = [
                    support_name(info.support).to_owned(),
                    info.lemma
                        .as_deref()
                        .map(esc)
                        .unwrap_or_else(|| String::from("<NONE>")),
                    got_v,
                    known.to_string(),
                    core.to_string(),
                    esc(&lk),
                    is_num.to_string(),
                    bl.to_string(),
                    is_deva.to_string(),
                ]
                .join("\t");
                let exp_row = cols[3..].join("\t");
                let res = if got_row == exp_row {
                    Ok(())
                } else {
                    Err(format!(
                        "word={word:?} ov={} got=[{got_row}] exp=[{exp_row}]",
                        cols[2]
                    ))
                };
                record(tag, line_no, res);
            }
            "ME_DEVA" => {
                let word = unesc(cols[1]);
                let ov = if cols[2] == "1" {
                    Some(shared_ov_view)
                } else {
                    None
                };
                let exp_valid = cols[3] == "true";
                let exp_dec = cols[4];
                let got_valid = NepaliMorphologyEngine::is_valid_inflected_devanagari(
                    &word, lex_ref, &morph, ov,
                );
                let got_dec = NepaliMorphologyEngine::decompose_devanagari(&word, lex_ref)
                    .map(|(a, b)| format!("{}|{}", esc(&a), esc(&b)))
                    .unwrap_or_else(|| String::from("<NONE>"));
                let res = if got_valid == exp_valid && got_dec == exp_dec {
                    Ok(())
                } else {
                    Err(format!(
                        "word={word:?} valid=({got_valid}/{exp_valid}) dec=({got_dec}/{exp_dec})"
                    ))
                };
                record(tag, line_no, res);
            }
            "ME_ROM" => {
                let rom = unesc(cols[1]);
                let ov = if cols[2] == "1" {
                    Some(shared_ov_view)
                } else {
                    None
                };
                let exp = cols.get(3).copied().unwrap_or("");
                let got = NepaliMorphologyEngine::decompose_romanized_inflection(&rom, lex_ref, ov);
                let res = compare_scored_pairs(&got, exp, &mut ulp_hits)
                    .map_err(|e| format!("rom={rom:?} ov={}: {e}", cols[2]));
                record(tag, line_no, res);
            }
            "ME_EROM" => {
                let rom = unesc(cols[1]);
                let ov = if cols[2] == "1" {
                    Some(shared_ov_view)
                } else {
                    None
                };
                let use_cur = cols[3] == "1";
                let exp = cols.get(4).copied().unwrap_or("");
                let cur_fn = |k: &str| curated_map.get(k).cloned();
                let got = NepaliMorphologyEngine::decompose_enhanced_romanized_inflection(
                    &rom,
                    lex_ref,
                    ov,
                    if use_cur { Some(&cur_fn) } else { None },
                );
                let res = compare_scored_pairs(&got, exp, &mut ulp_hits)
                    .map_err(|e| format!("rom={rom:?} ov={} cur={use_cur}: {e}", cols[2]));
                record(tag, line_no, res);
            }
            "BAKAMAN" => {
                let kind = cols[1];
                let res = if kind == "KEYS" {
                    let gn: String = BakamanKeyMapper::normal_keys().into_iter().collect();
                    let gs: String = BakamanKeyMapper::shift_keys().into_iter().collect();
                    if gn == unesc(cols[2]) && gs == unesc(cols[3]) {
                        Ok(())
                    } else {
                        Err(format!(
                            "keys got=({gn:?},{gs:?}) exp=({:?},{:?})",
                            unesc(cols[2]),
                            unesc(cols[3])
                        ))
                    }
                } else {
                    let code: u32 = cols[2].parse().unwrap();
                    let ch = char::from_u32(code).unwrap();
                    let gm = BakamanKeyMapper::map_ascii_key(ch, BakamanVariant::MppTraditional)
                        .map(str::to_owned);
                    let gp =
                        BakamanKeyMapper::map_ascii_key(ch, BakamanVariant::PreetiHalfConsonant)
                            .map(str::to_owned);
                    let em = opt_str(cols[3]);
                    let ep = opt_str(cols[4]);
                    if gm == em && gp == ep {
                        Ok(())
                    } else {
                        Err(format!(
                            "code={code} mpp=({gm:?}/{em:?}) preeti=({gp:?}/{ep:?})"
                        ))
                    }
                };
                record(tag, line_no, res);
            }
            "EDIT_COST" => {
                let a = unesc(cols[1]);
                let b = unesc(cols[2]);
                let cap = parse_d(cols[3]);
                let exp = parse_d(cols[4]);
                let got = ac.edit_cost(&a, &b, cap);
                let res = if floats_equal_strict(got, exp, &mut ulp_hits) {
                    Ok(())
                } else {
                    Err(format!(
                        "a={a:?} b={b:?} cap={cap} got={got:.12} exp={}",
                        cols[4]
                    ))
                };
                record(tag, line_no, res);
            }
            "AC_VALID" => {
                let word = unesc(cols[1]);
                let ov = if cols[2] == "1" {
                    Some(shared_ov_view)
                } else {
                    None
                };
                let exp_valid = cols[3] == "true";
                let exp_std = opt_str(cols[4]);
                let exp_conf = cols[5];
                let got_valid = ac.is_valid_word(&word, lex_ref, &morph, ov);
                let got_std = ac.standard_spelling(&word, lex_ref, &morph, ov);
                let got_conf =
                    spelling_conf_name(ac.spelling_confidence(&word, lex_ref, &morph, ov));
                let res = if got_valid == exp_valid && got_std == exp_std && got_conf == exp_conf {
                    Ok(())
                } else {
                    Err(format!(
                        "word={word:?} ov={} valid=({got_valid}/{exp_valid}) std=({got_std:?}/{exp_std:?}) conf=({got_conf}/{exp_conf})",
                        cols[2]
                    ))
                };
                record(tag, line_no, res);
            }
            "AC_CORR" => {
                let word = unesc(cols[1]);
                let max_cand: usize = cols[2].parse().unwrap();
                let allow_off = cols[3] == "1";
                let ov = if cols[4] == "1" {
                    Some(shared_ov_view)
                } else {
                    None
                };
                let exp_str = cols.get(5).copied().unwrap_or("");
                let ctx = IntelligenceContext {
                    lexicon: lex_ref,
                    language_model: None,
                    morphology: &morph,
                    overlay: ov,
                    allow_possibly_offensive: allow_off,
                };
                let got = ac
                    .corrections(&word, max_cand, &ctx, None)
                    .expect("corrections");
                let exp_items: Vec<&str> = if exp_str.is_empty() {
                    Vec::new()
                } else {
                    exp_str.split(';').collect()
                };
                let mut res = Ok(());
                if got.len() != exp_items.len() {
                    res = Err(format!(
                        "word={word:?} len got={} exp={exp_items:?} got={got:?}",
                        got.len()
                    ));
                } else {
                    for (i, (c, spec)) in got.iter().zip(exp_items.iter()).enumerate() {
                        let p: Vec<&str> = spec.split(':').collect();
                        let ew = unesc(p[0]);
                        let ecost = parse_d(p[1]);
                        let econf = parse_d(p[2]);
                        let efreq: u16 = p[3].parse().unwrap();
                        let epers = p[4] == "true";
                        let erec = p[5] == "true";
                        if c.word != ew
                            || !floats_equal_strict(c.cost, ecost, &mut ulp_hits)
                            || !floats_equal_strict(c.confidence, econf, &mut ulp_hits)
                            || c.frequency != efreq
                            || c.is_personal != epers
                            || c.is_recorded_alias != erec
                        {
                            res = Err(format!("word={word:?} corr[{i}] got={c:?} exp={spec}"));
                            break;
                        }
                    }
                }
                record(tag, line_no, res);
            }
            "AC_SUG" => {
                let word = unesc(cols[1]);
                let prev = opt_str(cols[2]);
                let prev_prev = opt_str(cols[3]);
                let max_cand: usize = cols[4].parse().unwrap();
                let opt_in = cols[5] == "1";
                let threshold = parse_d(cols[6]);
                let allow_off = cols[7] == "1";
                let ov = if cols[8] == "1" {
                    Some(shared_ov_view)
                } else {
                    None
                };
                let proper = cols[9] == "1";
                let use_lm = cols[10] == "1";
                let exp_str = cols.get(11).copied().unwrap_or("");
                let ctx = IntelligenceContext {
                    lexicon: lex_ref,
                    language_model: if use_lm { Some(lm_ref) } else { None },
                    morphology: &morph,
                    overlay: ov,
                    allow_possibly_offensive: allow_off,
                };
                let got = ac
                    .suggest_detailed(
                        &word,
                        prev.as_deref(),
                        prev_prev.as_deref(),
                        max_cand,
                        opt_in,
                        threshold,
                        proper,
                        &ctx,
                        None,
                    )
                    .expect("suggest");
                let res = compare_candidates(&got, exp_str, &mut ulp_hits).map_err(|e| {
                    format!(
                        "word={word:?} prev={prev:?} pp={prev_prev:?} opt={opt_in} lm={use_lm} ov={}: {e}",
                        cols[8]
                    )
                });
                record(tag, line_no, res);
            }
            "PRED_COMP" => {
                let pref = unesc(cols[1]);
                let prev = opt_str(cols[2]);
                let prev_prev = opt_str(cols[3]);
                let max_cand: usize = cols[4].parse().unwrap();
                let ov = if cols[5] == "1" {
                    Some(shared_ov_view)
                } else {
                    None
                };
                let allow_off = cols[6] == "1";
                let use_lm = cols[7] == "1";
                let exp_str = cols.get(8).copied().unwrap_or("");
                let ctx = IntelligenceContext {
                    lexicon: lex_ref,
                    language_model: if use_lm { Some(lm_ref) } else { None },
                    morphology: &morph,
                    overlay: ov,
                    allow_possibly_offensive: allow_off,
                };
                let got = pred
                    .predict_completions(
                        &pref,
                        prev.as_deref(),
                        prev_prev.as_deref(),
                        max_cand,
                        &ctx,
                        None,
                    )
                    .expect("predict_completions");
                let res = compare_candidates(&got, exp_str, &mut ulp_hits).map_err(|e| {
                    format!(
                        "pref={pref:?} prev={prev:?} pp={prev_prev:?} ov={} lm={use_lm}: {e}",
                        cols[5]
                    )
                });
                record(tag, line_no, res);
            }
            "PRED_NEXT" => {
                let prev = unesc(cols[1]);
                let prev_prev = opt_str(cols[2]);
                let max_cand: usize = cols[3].parse().unwrap();
                let ov = if cols[4] == "1" {
                    Some(shared_ov_view)
                } else {
                    None
                };
                let allow_off = cols[5] == "1";
                let use_lm = cols[6] == "1";
                let exp_str = cols.get(7).copied().unwrap_or("");
                let ctx = IntelligenceContext {
                    lexicon: lex_ref,
                    language_model: if use_lm { Some(lm_ref) } else { None },
                    morphology: &morph,
                    overlay: ov,
                    allow_possibly_offensive: allow_off,
                };
                let got = pred
                    .predict_next_words(&prev, prev_prev.as_deref(), max_cand, &ctx, None)
                    .expect("predict_next_words");
                let res = compare_candidates(&got, exp_str, &mut ulp_hits).map_err(|e| {
                    format!(
                        "prev={prev:?} pp={prev_prev:?} ov={} lm={use_lm}: {e}",
                        cols[4]
                    )
                });
                record(tag, line_no, res);
            }
            "PWK" => {
                let word = unesc(cols[1]);
                let exp_kind = cols[2];
                let exp_num = cols[3] == "true";
                let exp_tok = opt_str(cols[4]);
                let got_kind = pwk_name(PreviousWordKinds::of(&word, lex_ref, &morph));
                let got_num = PreviousWordKinds::is_number(&word);
                let got_tok = PreviousWordKinds::context_token(&word);
                let res = if got_kind == exp_kind && got_num == exp_num && got_tok == exp_tok {
                    Ok(())
                } else {
                    Err(format!(
                        "word={word:?} kind=({got_kind}/{exp_kind}) num=({got_num}/{exp_num}) tok=({got_tok:?}/{exp_tok:?})"
                    ))
                };
                record(tag, line_no, res);
            }
            "AKCC_HASH" => {
                let a = unesc(cols[1]);
                let b = unesc(cols[2]);
                let exp1: i32 = cols[3].parse().unwrap();
                let exp2: i32 = cols[4].parse().unwrap();
                let got1 = RomanContextClassTable::hash_of(&a) as i32;
                let got2 = RomanContextClassTable::hash_of_pair(&a, &b) as i32;
                let res = if got1 == exp1 && got2 == exp2 {
                    Ok(())
                } else {
                    Err(format!(
                        "a={a:?} b={b:?} h1=({got1}/{exp1}) h2=({got2}/{exp2})"
                    ))
                };
                record(tag, line_no, res);
            }
            "AKCC_TBL" => {
                let sub = cols[1];
                let res = match sub {
                    "SINGLE_BYTES" => {
                        let got = to_hex(&single_bytes);
                        if got == cols[2] {
                            Ok(())
                        } else {
                            Err(format!(
                                "single AKCC bytes mismatch len got={} exp={}",
                                got.len(),
                                cols[2].len()
                            ))
                        }
                    }
                    "PAIR_BYTES" => {
                        let got = to_hex(&pair_bytes);
                        if got == cols[2] {
                            Ok(())
                        } else {
                            Err(format!(
                                "pair AKCC bytes mismatch len got={} exp={}",
                                got.len(),
                                cols[2].len()
                            ))
                        }
                    }
                    "SINGLE_Q" => {
                        let word = unesc(cols[2]);
                        let exp_vals: Vec<f64> = cols[3].split(',').map(parse_d).collect();
                        let mut bad = None;
                        for (k, &ev) in PreviousWordKind::ALL.iter().zip(exp_vals.iter()) {
                            let gv = single_table.preference(&word, *k);
                            if !floats_equal_strict(gv, ev, &mut ulp_hits) {
                                bad = Some(format!("word={word:?} kind={k:?} got={gv} exp={ev}"));
                                break;
                            }
                        }
                        match bad {
                            None => Ok(()),
                            Some(e) => Err(e),
                        }
                    }
                    "PAIR_Q" => {
                        let prev = unesc(cols[2]);
                        let word = unesc(cols[3]);
                        let exp = parse_d(cols[4]);
                        let got = pair_table.pair_preference(&prev, &word);
                        if floats_equal_strict(got, exp, &mut ulp_hits) {
                            Ok(())
                        } else {
                            Err(format!("prev={prev:?} word={word:?} got={got} exp={exp}"))
                        }
                    }
                    other => Err(format!("unknown AKCC_TBL sub={other}")),
                };
                record(tag, line_no, res);
            }
            "CTX_RULE" => {
                let ci: usize = cols[1].parse().unwrap();
                let prev = opt_str(cols[2]);
                let base_spec = cols[3];
                let exp_scores_spec = cols[4];
                let exp_shifts_spec = cols.get(5).copied().unwrap_or("");
                let mut scores: Vec<(String, f64)> = base_spec
                    .split(',')
                    .filter(|s| !s.is_empty())
                    .map(|item| {
                        let p: Vec<&str> = item.split(':').collect();
                        (unesc(p[0]), parse_d(p[1]))
                    })
                    .collect();
                let orig_keys: Vec<String> = scores.iter().map(|(k, _)| k.clone()).collect();
                let rule = RomanContextRule::new(
                    Some(single_table.clone()),
                    rule_configs[ci].clone(),
                    Some(pair_table.clone()),
                );
                rule.apply(&mut scores, prev.as_deref(), lex_ref, &morph);
                let mut res = compare_score_map_csv(&scores, exp_scores_spec, &mut ulp_hits);
                if res.is_ok() {
                    if let Some(ref pv) = prev {
                        let got_shifts: Vec<(String, f64)> = orig_keys
                            .iter()
                            .map(|k| (k.clone(), rule.shift_of(k, pv, lex_ref, &morph)))
                            .collect();
                        res = compare_score_map_csv(&got_shifts, exp_shifts_spec, &mut ulp_hits);
                    }
                }
                record(
                    tag,
                    line_no,
                    res.map_err(|e| format!("ci={ci} prev={prev:?}: {e}")),
                );
            }
            "TLM_EVID" => {
                let pp = opt_str(cols[1]);
                let prev = opt_str(cols[2]);
                let base_spec = cols[3];
                let exp_scores_spec = cols[4];
                let exp_stands = cols[5];
                let mut scores: Vec<(String, f64)> = base_spec
                    .split(',')
                    .filter(|s| !s.is_empty())
                    .map(|item| {
                        let p: Vec<&str> = item.split(':').collect();
                        (unesc(p[0]), parse_d(p[1]))
                    })
                    .collect();
                let tlm = TypingLanguageModel::with_config(
                    lm_ref,
                    TypingLanguageModelConfig {
                        roman_context_weight: 0.5,
                        roman_context_cap: 3.5,
                        ..TypingLanguageModelConfig::default()
                    },
                );
                tlm.add_context_evidence(&mut scores, prev.as_deref(), pp.as_deref());
                let s1 = tlm.replacement_stands("नेपला", "नेपाल", prev.as_deref(), pp.as_deref());
                let s2 = tlm.replacement_stands("सरकर", "सरकार", prev.as_deref(), pp.as_deref());
                let got_stands = format!("{s1},{s2}");
                let mut res = compare_score_map_csv(&scores, exp_scores_spec, &mut ulp_hits);
                if res.is_ok() && got_stands != exp_stands {
                    res = Err(format!("stands got={got_stands} exp={exp_stands}"));
                }
                record(
                    tag,
                    line_no,
                    res.map_err(|e| format!("pp={pp:?} prev={prev:?}: {e}")),
                );
            }
            other => panic!("unknown parity tag {other} on line {line_no}"),
        }
    }

    let mut total_compared = 0usize;
    let mut total_equal = 0usize;
    let mut total_diff = 0usize;
    println!("\n=== Intelligence Parity Report ({label}) ===");
    println!(
        "{:<14} {:>8} {:>8} {:>9}",
        "Tag", "Compared", "Equal", "Different"
    );
    for (tag, st) in &stats {
        println!(
            "{:<14} {:>8} {:>8} {:>9}",
            tag, st.compared, st.equal, st.different
        );
        total_compared += st.compared;
        total_equal += st.equal;
        total_diff += st.different;
    }
    println!(
        "{:<14} {:>8} {:>8} {:>9}",
        "TOTAL", total_compared, total_equal, total_diff
    );
    println!(
        "Float audit: total={} bit_exact={} ulp_1={} ulp_2_to_4={} max_ulp={}",
        ulp_hits.total, ulp_hits.bit_exact, ulp_hits.ulp_1, ulp_hits.ulp_2_to_4, ulp_hits.max_ulp
    );

    if total_diff > 0 {
        println!("\nFirst differences per failing tag:");
        for (tag, st) in &stats {
            if st.different > 0 {
                println!("-- {tag} ({} diffs) --", st.different);
                for d in &st.first_diffs {
                    println!("  {d}");
                }
            }
        }
        panic!("Intelligence parity failed ({label}): {total_diff} differences out of {total_compared}");
    }
}

#[test]
fn intelligence_ci_sample_parity() {
    let sample =
        PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("tests/data/intelligence_parity_sample.tsv");
    assert!(
        sample.is_file(),
        "Missing committed CI sample at {}",
        sample.display()
    );
    let len = std::fs::metadata(&sample).unwrap().len();
    assert!(
        len < 200 * 1024,
        "CI sample {} is {} bytes, must be < 200 KB",
        sample.display(),
        len
    );
    run_parity_file(&sample, "CI sample");
}

#[test]
fn intelligence_full_scratch_parity() {
    let Ok(path) = std::env::var("AKSHAR_INTELLIGENCE_PARITY_FILE") else {
        println!("Skipping full intelligence parity: set AKSHAR_INTELLIGENCE_PARITY_FILE to run");
        return;
    };
    let p = PathBuf::from(&path);
    assert!(
        p.is_file(),
        "AKSHAR_INTELLIGENCE_PARITY_FILE does not exist: {}",
        p.display()
    );
    run_parity_file(&p, "full scratch dump");
}
