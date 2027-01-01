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
//
// ---
// Curated non-English-colliding Nepali direct transliteration aliases, elongation normalization,
// chat probe rewriting, orthographic skeleton snapping, and compound splitting adapt linguistic
// concepts and `direct_ne.tsv` from NikitHamal/transliteration (MIT License, Copyright (c) 2026
// Nikit Hamal), mirroring `DirectNepaliAliasesData.kt` and `NikitInspiredEnhancements.kt`.

//! Architecture A (model-free) transliteration enhancements and curated direct Nepali aliases.
//!
//! Mirrors `NikitInspiredEnhancements.kt`, `DirectNepaliAliasesData.kt`, and the eyelash-ra and
//! Devanagari skeleton helpers called by them.

use std::collections::{HashMap, HashSet};
use std::sync::OnceLock;

use crate::traits::{MorphologyAnalyzer, NepaliLexiconStore};
use crate::translit::phonetics::{phonetic_fidelity, PhoneticScratch};
use crate::translit::transliterator::{entry_order, frequency_norm, lookup_romanized};
use crate::translit::unicode::{normalize_devanagari, EYELASH_RA, LETTER_RA, VIRAMA, ZWJ};
use crate::types::{LexiconEntry, SpellingLevel, TransliterationMode};

/// Feature-flagged configuration for Architecture A (model-free) transliteration enhancements.
/// Mirrors `TransliterationEnhancementConfig`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct TransliterationEnhancementConfig {
    pub enabled: bool,
    pub enable_chat_normalization: bool,
    pub enable_direct_nepali_aliases: bool,
    pub enable_orthographic_snap: bool,
    pub enable_enhanced_morphology: bool,
    pub enable_compound_split: bool,
    pub enable_enhanced_lattice: bool,
    pub enable_aspiration_fidelity: bool,
    pub mode: TransliterationMode,
}

impl TransliterationEnhancementConfig {
    pub const DISABLED: Self = Self {
        enabled: false,
        enable_chat_normalization: true,
        enable_direct_nepali_aliases: true,
        enable_orthographic_snap: true,
        enable_enhanced_morphology: true,
        enable_compound_split: true,
        enable_enhanced_lattice: true,
        enable_aspiration_fidelity: true,
        mode: TransliterationMode::BilingualMixed,
    };

    pub const ARCHITECTURE_A: Self = Self {
        enabled: true,
        ..Self::DISABLED
    };

    pub const ARCHITECTURE_A_NEPALI_ONLY: Self = Self {
        enabled: true,
        mode: TransliterationMode::NepaliOnly,
        ..Self::DISABLED
    };
}

impl Default for TransliterationEnhancementConfig {
    fn default() -> Self {
        Self::ARCHITECTURE_A
    }
}

const VERB_CHHU_SUFFIXES: [&str; 5] = ["छौं", "छौँ", "छौ", "छु", "छ"];
const HARU_POSTPOSITIONS: [&str; 14] = [
    "लाई",
    "मा",
    "को",
    "का",
    "की",
    "ले",
    "बाट",
    "सँग",
    "सित",
    "देखि",
    "सम्म",
    "प्रति",
    "मध्ये",
    "द्वारा",
];
const Y_PAST_TAILS: [&str; 5] = ["यो", "यौ", "यौँ", "यौं", "योस्"];

const SNAP_MIN_FREQ: u16 = 80;
const SNAP_DOMINANCE_RATIO: u32 = 4;
const SNAP_DOMINANT_SHORT_CIRCUIT_FREQ: u16 = 260;
const MAX_COMPOUND_CANDIDATES: usize = 4;

/// Collapses expressive key elongation (`paraaaaa` -> `paraa`, `ramroooo` -> `ramro`,
/// `hunxaaaa` -> `hunxa`) while keeping standard two-letter vowel pairs (`aa`, `ee`, `ii`, `oo`,
/// `uu`) intact.
pub fn normalize_elongation(lower_roman: &str) -> String {
    let chars: Vec<char> = lower_roman.chars().collect();
    let n = chars.len();
    if n < 3 {
        return lower_roman.to_owned();
    }
    let mut out = String::with_capacity(lower_roman.len());
    let mut i = 0usize;
    while i < n {
        let ch = chars[i];
        let mut j = i + 1;
        while j < n && chars[j] == ch {
            j += 1;
        }
        let run = j - i;
        let is_vowel = matches!(ch, 'a' | 'e' | 'i' | 'o' | 'u');
        let keep = if run >= 3 && is_vowel && j == n && ch == 'o' {
            1
        } else if run >= 3 && is_vowel {
            if matches!(ch, 'a' | 'i' | 'u') {
                2
            } else {
                1
            }
        } else if run >= 3 {
            1
        } else {
            run
        };
        for _ in 0..keep {
            out.push(ch);
        }
        i = j;
    }
    out
}

/// Rewrites informal Nepali chat spellings (`yesto` -> `yasto`, `testo` -> `tyasto`,
/// `vayo` -> `bhayo`, `garirakheko` -> `gariraheko`) into a secondary probe string.
pub fn chat_alt_roman(lower_roman: &str) -> String {
    let chars: Vec<char> = lower_roman.chars().collect();
    if chars.len() < 4 {
        return lower_roman.to_owned();
    }
    let mut a = lower_roman.to_owned();
    if chars[0] == 'y'
        && chars[1] == 'e'
        && chars[2].is_ascii_lowercase()
        && chars[3].is_ascii_lowercase()
    {
        let mut s = String::with_capacity(a.len());
        s.push_str("ya");
        s.push_str(&lower_roman[2..]);
        a = s;
    } else if chars[0] == 't' && chars[1] == 'e' && matches!(chars[2], 's' | 'h' | 't') {
        let mut s = String::with_capacity(a.len() + 1);
        s.push_str("tya");
        s.push_str(&lower_roman[2..]);
        a = s;
    }
    if a.contains('v') {
        a = a.replace('v', "bh");
    }
    if let Some(idx) = a.find("irakhe") {
        let mut s = String::with_capacity(a.len());
        s.push_str(&a[..idx]);
        s.push_str("irahe");
        s.push_str(&a[idx + 6..]);
        a = s;
    }
    a
}

/// Returns curated non-English-colliding Nepali direct candidates for `lower_roman`, or `None`.
pub fn direct_candidates(lower_roman: &str) -> Option<Vec<String>> {
    direct_alias_map()
        .get(lower_roman)
        .map(|list| list.iter().map(|&s| s.to_owned()).collect())
}

/// Returns all curated Romanized Nepali alias keys, sorted deterministically.
pub fn curated_romanized_aliases() -> Vec<String> {
    let mut keys: Vec<String> = direct_alias_map().keys().map(|&s| s.to_owned()).collect();
    keys.sort();
    keys
}

/// Orthographic-variant equivalence key (`hdkey`), matching `NikitInspiredEnhancements.orthographicKey`.
pub fn orthographic_key(devanagari: &str) -> String {
    if devanagari.is_empty() {
        return String::new();
    }
    let nfc = normalize_devanagari(devanagari);
    orthographic_key_normalized(&nfc)
}

/// Fast path for lexicon entries that are already NFC-normalized.
pub fn orthographic_key_normalized(nfc: &str) -> String {
    if nfc.is_empty() {
        return String::new();
    }
    let chars: Vec<char> = nfc.chars().collect();
    let n = chars.len();
    let mut out = String::with_capacity(nfc.len());
    let mut i = 0usize;
    while i < n {
        let c = match chars[i] {
            'ी' => 'ि',
            'ू' => 'ु',
            'ई' => 'इ',
            'ऊ' => 'उ',
            'ँ' => 'ं',
            'श' | 'ष' => 'स',
            other => other,
        };
        if matches!(c, 'ङ' | 'ञ' | 'ण' | 'न') && i + 1 < n && chars[i + 1] == VIRAMA {
            out.push('ं');
            i += 2;
        } else {
            out.push(c);
            i += 1;
        }
    }
    out
}

/// Computes the canonical Devanagari phonetic skeleton of `word` (matching
/// `AksharBinaryLexicon.devanagariSkeleton` bit-for-bit).
pub fn devanagari_skeleton(word: &str) -> String {
    if word.is_empty() {
        return String::new();
    }
    let normalized = normalize_devanagari(word);
    let mut out = String::with_capacity(normalized.len());
    let mut last_pushed: Option<char> = None;
    for c in normalized.chars() {
        let code = c as u32;
        if code == 0x093C
            || code == 0x094D
            || (0x0900..=0x0903).contains(&code)
            || (0x093E..=0x094C).contains(&code)
            || code == 0x094E
            || code == 0x094F
            || (0x0955..=0x0957).contains(&code)
            || code == 0x0962
            || code == 0x0963
            || code == 0x200C
            || code == 0x200D
            || c == '-'
        {
            continue;
        }
        let folded = match c {
            '\u{0936}' | '\u{0937}' => '\u{0938}',
            '\u{0935}' => '\u{092C}',
            '\u{0923}' | '\u{091E}' | '\u{0919}' | '\u{0929}' => '\u{0928}',
            '\u{091F}' => '\u{0924}',
            '\u{0920}' => '\u{0925}',
            '\u{0921}' => '\u{0926}',
            '\u{0922}' => '\u{0927}',
            '\u{0908}' => '\u{0907}',
            '\u{090A}' => '\u{0909}',
            '\u{0910}' => '\u{090F}',
            '\u{0914}' => '\u{0913}',
            '\u{0906}' => '\u{0905}',
            '\u{0933}' | '\u{0934}' => '\u{0932}',
            '\u{0931}' => '\u{0930}',
            other => other,
        };
        let fcode = folded as u32;
        let keep = (0x0904..=0x0939).contains(&fcode)
            || fcode == 0x0950
            || (0x0958..=0x0961).contains(&fcode);
        if !keep {
            continue;
        }
        if last_pushed != Some(folded) {
            out.push(folded);
            last_pushed = Some(folded);
        }
    }
    out
}

/// Returns `true` when `word` has a `र्` + `य` cluster written without the eyelash joiner
/// (mirroring `NepaliOrthography.hasPlainRaYa`).
pub fn has_plain_ra_ya(word: &str) -> bool {
    let chars: Vec<char> = word.chars().collect();
    let mut from = 0usize;
    while let Some(at) = index_of_ra_virama_ya(&chars, from) {
        if chars[at + 2] != ZWJ {
            return true;
        }
        from = at + 2;
    }
    false
}

fn index_of_ra_virama_ya(chars: &[char], from: usize) -> Option<usize> {
    let mut i = from;
    while i + 2 < chars.len() {
        if chars[i] == LETTER_RA && chars[i + 1] == VIRAMA {
            let next = chars[i + 2];
            let is_cluster = next == '\u{092F}'
                || (next == ZWJ && i + 3 < chars.len() && chars[i + 3] == '\u{092F}');
            let subjoined = i > 0 && chars[i - 1] == VIRAMA;
            if is_cluster && !subjoined {
                return Some(i);
            }
        }
        i += 1;
    }
    None
}

/// Mirrors `NepaliOrthography.normalizeEyelashRa` using `NepaliLexiconStore` and
/// `MorphologyAnalyzer`.
pub fn normalize_eyelash_ra(
    word: &str,
    lexicon: &dyn NepaliLexiconStore,
    morphology: &dyn MorphologyAnalyzer,
) -> String {
    let mut result = word.to_owned();
    let mut from = 0usize;
    loop {
        let chars: Vec<char> = result.chars().collect();
        let Some(at) = index_of_ra_virama_ya(&chars, from) else {
            break;
        };
        let has_joiner = chars[at + 2] == ZWJ;
        if !has_joiner {
            let mut candidate = String::with_capacity(result.len() + ZWJ.len_utf8());
            for &c in &chars[..at + 2] {
                candidate.push(c);
            }
            candidate.push(ZWJ);
            for &c in &chars[at + 2..] {
                candidate.push(c);
            }
            let tail: String = chars[at + 2..].iter().collect();
            if prefers_eyelash(&candidate, &tail, lexicon, morphology) {
                result = candidate;
            }
        } else {
            let mut plain = String::with_capacity(result.len());
            for &c in &chars[..at + 2] {
                plain.push(c);
            }
            for &c in &chars[at + 3..] {
                plain.push(c);
            }
            let tail: String = chars[at + 3..].iter().collect();
            if !prefers_eyelash(&result, &tail, lexicon, morphology)
                && !is_word_known(&result, lexicon, morphology)
                && is_word_known(&plain, lexicon, morphology)
            {
                result = plain;
            }
        }
        from = at + 2;
    }
    result
}

fn prefers_eyelash(
    candidate: &str,
    tail: &str,
    lexicon: &dyn NepaliLexiconStore,
    morphology: &dyn MorphologyAnalyzer,
) -> bool {
    if Y_PAST_TAILS.contains(&tail) {
        let rec = morphology.recognise(candidate, lexicon, None, false, true);
        if rec.spelling != Some(SpellingLevel::Joined) {
            if let Some(ref root) = rec.root {
                if root.ends_with("नु") && (rec.is_form || rec.is_listed) {
                    return true;
                }
            }
        }
    }
    let rec = morphology.recognise(candidate, lexicon, None, true, false);
    if rec.is_listed && !rec.is_personal {
        let elig = lexicon.eligibility_of_flags(
            rec.flags,
            crate::types::LexiconFeature::DictionaryLookup,
            true,
            false,
        );
        if !elig.recognized {
            return false;
        }
        return candidate.contains(EYELASH_RA);
    }
    rec.root
        .as_deref()
        .is_some_and(|lemma| lemma.contains(EYELASH_RA))
}

fn is_word_known(
    word: &str,
    lexicon: &dyn NepaliLexiconStore,
    morphology: &dyn MorphologyAnalyzer,
) -> bool {
    if word.is_empty() {
        return false;
    }
    let rec = morphology.recognise(word, lexicon, None, true, false);
    if rec.is_listed && !rec.is_personal {
        return lexicon
            .eligibility_of_flags(
                rec.flags,
                crate::types::LexiconFeature::DictionaryLookup,
                true,
                false,
            )
            .recognized;
    }
    rec.is_personal || rec.is_form || rec.is_weak_form
}

/// Applies lightweight Nepal Academy orthographic normalization (mirroring
/// `NikitInspiredEnhancements.canonicalizeOrthography`).
pub fn canonicalize_orthography(
    candidate: &str,
    lower_roman: &str,
    lexicon: &dyn NepaliLexiconStore,
    morphology: &dyn MorphologyAnalyzer,
) -> String {
    if candidate.is_empty() {
        return String::new();
    }
    let mut w = candidate.to_owned();

    // `गर्यो` -> `गर्‍यो`: eyelash-ra of a verb stem in `र्` before a `य` ending.
    if has_plain_ra_ya(&w) {
        w = normalize_eyelash_ra(&w, lexicon, morphology);
    }

    // Mirror Kotlin `NikitInspiredEnhancements.canonicalizeOrthography`:
    // `if (w.endsWith("उन्छु")) w = w.dropLast(4) + "उँछु"`.
    // Note: "उन्छु" has 5 UTF-16 code units (उ न ् छ ु), so Kotlin's `dropLast(4)` leaves the
    // leading `उ` and produces `उउँछु`. Preserved for exact parity.
    if w.ends_with("उन्छु") {
        if let Some(stem) = w.strip_suffix("न्छु") {
            w = format!("{stem}उँछु");
        }
    }
    if let Some(rest) = w.strip_prefix("तपाईँ") {
        return format!("तपाईं{rest}");
    }
    if let Some(rest) = w.strip_prefix("तपाई") {
        if !w.starts_with("तपाईं") {
            return format!("तपाईं{rest}");
        }
    }
    if lower_roman.contains("irahechh") || lower_roman.contains("irahex") {
        for &suf in &VERB_CHHU_SUFFIXES {
            if let Some(rest) = w.strip_suffix(suf) {
                if rest.ends_with("िरहे") {
                    return format!("{rest}को {suf}");
                }
                break;
            }
        }
    }

    // Normalize plural suffix `हरु` -> Nepal Academy standard `हरू` when not mid-root.
    if w.chars().count() >= 5 && w.contains("हरु") {
        let mut search_from = 0usize;
        while let Some(rel_pos) = w[search_from..].find("हरु") {
            let pos = search_from + rel_pos;
            let char_pos = w[..pos].chars().count();
            let rest = &w[pos + "हरु".len()..];
            if char_pos >= 2
                && (rest.is_empty()
                    || HARU_POSTPOSITIONS.contains(&rest)
                    || rest.starts_with("मध्ये"))
            {
                w = format!("{}हरू{rest}", &w[..pos]);
                break;
            }
            search_from = pos + "हरु".len();
        }
    }

    // Do not snap vowel lengths or sibilants when the user explicitly specified them.
    if lower_roman.contains("ii")
        || lower_roman.contains("ee")
        || lower_roman.contains("oo")
        || lower_roman.contains("uu")
    {
        return w;
    }
    if lower_roman.contains("sh") && (w.contains('श') || w.contains('ष')) {
        return w;
    }

    let cur_freq = lexicon.frequency_of(&w);
    if cur_freq >= SNAP_DOMINANT_SHORT_CIRCUIT_FREQ {
        return w;
    }
    let target_hd_key = orthographic_key(&w);
    let mut best_word = w.clone();
    let mut best_freq = cur_freq;
    for entry in deva_skeleton_candidates(&w, 12, lexicon) {
        if entry.word == w || entry.is_extended_vocabulary() {
            continue;
        }
        if entry.frequency <= best_freq {
            continue;
        }
        if entry.frequency < SNAP_MIN_FREQ
            || u32::from(cur_freq) * SNAP_DOMINANCE_RATIO > u32::from(entry.frequency)
        {
            continue;
        }
        if orthographic_key_normalized(&entry.word) == target_hd_key {
            best_word = entry.word;
            best_freq = entry.frequency;
        }
    }
    best_word
}

/// Mirrors `NepaliCoreLexicon.devaSkeletonCandidates`.
fn deva_skeleton_candidates(
    word: &str,
    limit: usize,
    lexicon: &dyn NepaliLexiconStore,
) -> Vec<LexiconEntry> {
    if limit == 0 || word.is_empty() {
        return Vec::new();
    }
    let sk = devanagari_skeleton(word);
    if sk.is_empty() {
        return Vec::new();
    }

    let mut seen: HashSet<String> = HashSet::new();
    let mut merged: Vec<LexiconEntry> = Vec::new();
    let mut collect = |key: &str, cap: usize| {
        for e in lexicon.lookup_deva_skeleton(key, cap) {
            if seen.insert(e.word.clone()) {
                merged.push(e);
            }
        }
    };
    collect(&sk, limit);
    let sk_chars: Vec<char> = sk.chars().collect();
    if sk_chars.len() >= 4 {
        let per_variant_cap = (limit / 2).max(16);
        let mut seen_variants: HashSet<String> = HashSet::with_capacity(sk_chars.len());
        for i in 0..sk_chars.len() {
            let mut variant = String::with_capacity(sk.len());
            for (idx, &ch) in sk_chars.iter().enumerate() {
                if idx != i {
                    variant.push(ch);
                }
            }
            if !variant.is_empty() && seen_variants.insert(variant.clone()) {
                collect(&variant, per_variant_cap);
            }
        }
    }
    if merged.is_empty() {
        return Vec::new();
    }
    let cfg = lexicon.eligibility_config();
    merged.sort_by(|a, b| entry_order(a, b, cfg.tiers_enabled));
    merged.truncate(limit);
    merged
}

/// Splits long unseen Romanized tokens (`len >= 9`) into two known lexicon words when both halves
/// have high-quality exact/loose lexicon matches.
pub fn decompose_compound(
    lower_roman: &str,
    lexicon: &dyn NepaliLexiconStore,
    scratch: &mut PhoneticScratch,
) -> Vec<(String, f64)> {
    let bytes = lower_roman.as_bytes();
    if bytes.len() < 9 || !bytes.iter().all(u8::is_ascii_lowercase) {
        return Vec::new();
    }
    let mut best: HashMap<String, f64> = HashMap::new();
    for split in 3..=(bytes.len() - 3) {
        let left_roman = &lower_roman[..split];
        let right_roman = &lower_roman[split..];
        let left_hits = top_exact_lexicon_halves(left_roman, lexicon, 2, scratch);
        if left_hits.is_empty() {
            continue;
        }
        let right_hits = top_exact_lexicon_halves(right_roman, lexicon, 2, scratch);
        if right_hits.is_empty() {
            continue;
        }
        for (lw, lf, lq) in &left_hits {
            for (rw, rf, rq) in &right_hits {
                let mut combined = String::with_capacity(lw.len() + rw.len());
                combined.push_str(lw);
                combined.push_str(rw);
                let min_freq = (*lf).min(*rf);
                let score = 3.1 + 0.85 * lq.min(*rq) + 0.55 * frequency_norm(min_freq);
                let entry = best.entry(combined).or_insert(f64::NEG_INFINITY);
                if score > *entry {
                    *entry = score;
                }
            }
        }
    }
    if best.is_empty() {
        return Vec::new();
    }
    let mut out: Vec<(String, f64)> = best.into_iter().collect();
    out.sort_by(|a, b| b.1.total_cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
    out.truncate(MAX_COMPOUND_CANDIDATES);
    out
}

fn top_exact_lexicon_halves(
    part: &str,
    lexicon: &dyn NepaliLexiconStore,
    max_count: usize,
    scratch: &mut PhoneticScratch,
) -> Vec<(String, u16, f64)> {
    let matches = lookup_romanized(part, lexicon, scratch);
    if matches.is_empty() {
        return Vec::new();
    }
    let mut out: Vec<(String, u16, f64)> = Vec::with_capacity(max_count + 1);
    for m in matches {
        if m.quality < 0.95 {
            continue;
        }
        if m.entry.word.chars().count() < 2 {
            continue;
        }
        if m.entry.is_extended_vocabulary() && !m.auto_exact {
            continue;
        }
        if m.entry.word.ends_with(VIRAMA) {
            continue;
        }
        let fidelity = if m.explicit_alias {
            1.0
        } else {
            phonetic_fidelity(
                part,
                &m.entry.word,
                Some(&m.romanization),
                false,
                None,
                None,
                None,
                scratch,
            )
        };
        if fidelity < 0.82 {
            continue;
        }
        out.push((m.entry.word, m.entry.frequency, fidelity));
    }
    if out.is_empty() {
        return Vec::new();
    }
    out.sort_by(|a, b| {
        let sa = a.2 + 0.35 * frequency_norm(a.1);
        let sb = b.2 + 0.35 * frequency_norm(b.1);
        sb.total_cmp(&sa).then_with(|| a.0.cmp(&b.0))
    });
    out.truncate(max_count);
    out
}

fn direct_alias_map() -> &'static HashMap<&'static str, Vec<&'static str>> {
    static MAP: OnceLock<HashMap<&'static str, Vec<&'static str>>> = OnceLock::new();
    MAP.get_or_init(|| {
        let mut map: HashMap<&'static str, Vec<&'static str>> = HashMap::with_capacity(768);
        for raw in [DIRECT_ALIASES_RAW_TSV, AKSHAR_CURATED_TSV] {
            for line in raw.lines() {
                if line.is_empty() {
                    continue;
                }
                let mut parts = line.split('\t');
                let Some(key) = parts.next() else {
                    continue;
                };
                if key.is_empty() {
                    continue;
                }
                let cands: Vec<&'static str> = parts.filter(|s| !s.is_empty()).collect();
                if !cands.is_empty() {
                    map.insert(key, cands);
                }
            }
        }
        map
    })
}

const DIRECT_ALIASES_RAW_TSV: &str = "\
aaeko\tआएको
aaena\tआएन
aaera\tआएर
aafai\tआफै
aafnai\tआफ्नै
aafno\tआफ्नो
aako\tआएको\tआको
aama\tआमा
aath\tआठ
aauchha\tआउँछ
aauchhu\tआउँछु
aaunchhu\tआउँछु
aauxa\tआउँछ
aauxu\tआउँछु
aayena\tआएन
aayera\tआएर
aayesi\tआएपछि
aayo\tआयो
abhyaas\tअभ्यास
abhyas\tअभ्यास
adhyayan\tअध्ययन
ae\tए
afai\tआफै
afu\tआफू
agadi\tअगाडि
ahile\tअहिले
aj\tआज
aja\tआज
alik\tअलिक
alikati\tअलिकति
ama\tआमा
angreji\tअङ्ग्रेजी\tअंग्रेजी
ani\tअनि
ank\tअङ्क\tअंक
anka\tअङ्क
artha\tअर्थ
aru\tअरू
arulai\tअरूलाई
aunchhu\tआउँछु
aunuhos\tआउनुहोस्
aunus\tआउनुस्
auxa\tआउँछ
bacha\tबच्चा
bachcha\tबच्चा
bahini\tबहिनी
bajai\tबज्यै
bajar\tबजार
baje\tबाजे
bakya\tवाक्य
baras\tवर्ष
barsha\tवर्ष
bascha\tबस्छ
basesi\tबसेपछि
basnus\tबस्नुस्
basyo\tबस्यो
bata\tबाट
bazar\tबजार
beluka\tबेलुका
belukaa\tबेलुका
bhaeko\tभएको
bhaena\tभएन
bhaera\tभएर
bhai\tभाइ\tभाई
bhaisakyo\tभइसक्यो
bhaktapur\tभक्तपुर
bhanchhu\tभन्छु
bhanda\tभन्दा
bhandai\tभन्दै
bhane\tभने
bhanera\tभनेर
bhannus\tभन्नुस्
bhanxu\tभन्छु
bhanyo\tभन्यो
bhasa\tभाषा
bhasha\tभाषा
bhat\tभात
bhauju\tभाउजु
bhaye\tभए
bhayeko\tभएको
bhayena\tभएन
bhayera\tभएर
bhayo\tभयो
bholi\tभोलि
bidyalaya\tविद्यालय
bidyarthi\tविद्यार्थी
bigyan\tविज्ञान
biha\tबिहे
bihana\tबिहान
bihe\tबिहे
birsinu\tबिर्सनु
bua\tबुवा
buba\tबुबा
bujhchhu\tबुझ्छु
bujhe\tबुझे
bujhinchha\tबुझिन्छ
bujhyo\tबुझ्यो
buwa\tबुवा
byakaran\tव्याकरण
cha\tछ
chahanchhu\tचाहन्छु
chahi\tचाहिँ
chahin\tचाहिँ
chahina\tचाहिँदैन
chahinchha\tचाहिन्छ
chahiyo\tचाहियो
chai\tचाहिँ\tचाई
chaina\tछैन
char\tचार
chara\tचरा
chha\tछ
chhaina\tछैन
chhan\tछन्
chhatra\tछात्र
chhatrachhatra\tछात्रछात्रा
chhau\tछौ
chhaun\tछौँ
chheu\tछेउ
chhin\tछिन्\tछिन
chhitai\tछिट्टै\tछिटै
chhittai\tछिट्टै
chhu\tछु
chiya\tचिया
chiyaa\tचिया
chowmein\tचाउमिन
dai\tदाइ\tदाजु
daju\tदाजु
dal\tदाल
dar\tडर\tदर
das\tदश\tदस
dasisakeko\tडसिसकेको
dasnu\tडस्नु
dasyo\tडस्यो
dauda\tदौड
daudanu\tदौडनु
dekhchhu\tदेख्छु
dekhi\tदेखि
dekhxu\tदेख्छु
dekhyo\tदेख्यो
desh\tदेश
deu\tदेऊ
dhanna\tधन्न
dhannai\tझन्डै
dhanyabad\tधन्यवाद
dhanyawad\tधन्यवाद
dherai\tधेरै
didi\tदिदी
din\tदिन
dinuhos\tदिनुहोस्
dinus\tदिनुस्
dudh\tदूध
ek\tएक
ekchoti\tएकचोटि
fachcha\tफच्चा
feri\tफेरि
gaeko\tगएको
gaena\tगएन
gaera\tगएर
gaiz\tगाइज
gana\tगाना\tगान
ganit\tगणित
gara\tगर
garchha\tगर्छ
garchhau\tगर्छौ
garchhu\tगर्छु
gardai\tगर्दै
gardina\tगर्दिन
gareko\tगरेको
garera\tगरेर
garesi\tगरेपछि
garnu\tगर्नु
garnuhos\tगर्नुहोस्
garnus\tगर्नुस्
garxa\tगर्छ
garxu\tगर्छु
garyau\tगर्यौ
garyo\tगर्यो
gau\tगाउँ
gaun\tगाउँ
gaunpalika\tगाउँपालिका
gayena\tगएन
gayera\tगएर
gayesi\tगएपछि
gayo\tगयो
gda\tगर्दा
ghar\tघर
gharbata\tघरबाट
gharkam\tघरकाम
gharma\tघरमा
grda\tगर्दा
grihakarya\tगृहकार्य
grne\tगर्ने
grnu\tगर्नु
grxa\tगर्छ
grxu\tगर्छु
guyz\tगाइज
haha\tहाहा
hai\tहै
hajar\tहजार
hajur\tहजुर
hami\tहामी
hamilai\tहामीलाई
hamile\tहामीले
hamle\tहामीले
hamro\tहाम्रो
hanchha\tहान्छ
hande\tहान्देँ
hano\tहान्यो
hanxa\tहान्छ
hanyo\tहान्यो
hapta\tहप्ता
haru\tहरू\tहरु
haryo\tहरायो\tहार्यो
hasdai\tहाँस्दै
hasera\tहाँसेर
hasna\tहाँस्न
hasne\tहाँस्ने
hasyau\tहाँस्यौँ
hasyo\tहाँस्यो
hehe\tहेहे
herchhu\tहेर्छु
hernus\tहेर्नुस्
herxu\tहेर्छु
hijo\tहिजो
hoina\tहोइन
hola\tहोला
hudaina\tहुँदैन
huncha\tहुन्छ
hunchha\tहुन्छ
hunna\tहुन्न
hunu\tहुनु
hunxa\tहुन्छ
jaanchhu\tजान्छु
jaane\tजाने
jaanxu\tजान्छु
jaaun\tजाऊँ
janchhu\tजान्छु
jau\tजाऊँ
jhandai\tझन्डै
jilla\tजिल्ला
k\tके
ka\tका
kaam\tकाम
kabita\tकविता
kaha\tकहाँ
kahan\tकहाँ
kahile\tकहिले
kaile\tकहिले
kaksha\tकक्षा
kakshama\tकक्षामा
kakshya\tकक्षा
kalam\tकलम
kam\tकाम
kapi\tकापी
kasari\tकसरी
kasko\tकसको
kasle\tकसले
kasto\tकस्तो
katha\tकथा
kathmandu\tकाठमाडौँ\tकाठमाडौँ
kati\tकति
kavita\tकविता
ke\tके
kehi\tकेही
kei\tकेही
keta\tकेटा
keti\tकेटी
khaanu\tखानु
khaaunchhu\tखाउँछु
khaera\tखाएर
khai\tखै
khana\tखाना
khanchhu\tखान्छु
khanxu\tखान्छु
khatra\tखतरा
khayena\tखाएन
khayera\tखाएर
khayesi\tखाएपछि
khayo\tखायो
khel\tखेल
khelchhu\tखेल्छु
khelnu\tखेल्नु
khtra\tखतरा
khushi\tखुसी
khusi\tखुसी
khusii\tखुसी
ki\tकी\tकि
kina\tकिन
kinabhane\tकिनभने
kinye\tकिने
kitab\tकिताब
kitabharu\tकिताबहरू
kolej\tकलेज
kripaya\tकृपया
kripya\tकृपया
kun\tकुन
kunai\tकुनै
laagchha\tलाग्छ
lagchha\tलाग्छ
lagxa\tलाग्छ
lagyo\tलाग्यो
lai\tलाई
lakh\tलाख
lalitpur\tललितपुर
lekh\tलेख
lekhchhu\tलेख्छु
lekhnu\tलेख्नु
linuhos\tलिनुहोस्
lol\tलोल
lyayera\tल्याएर
maaf\tमाफ
maaph\tमाफ
mahavidyalaya\tमहाविद्यालय
mahila\tमहिला
mahina\tमहिना
majja\tमज्जा\tमजा
malai\tमलाई
manche\tमान्छे
manchhe\tमान्छे
manis\tमानिस
mazaa\tमजा
mazza\tमज्जा
mera\tमेरा
meri\tमेरी
mero\tमेरो
mitho\tमीठो
mitra\tमित्र
momo\tमोमो
motai\tमोटाइ
nabirsinu\tनबिर्सनु
nagarpalika\tनगरपालिका
nai\tनै
namaskar\tनमस्कार
namaste\tनमस्ते
naramro\tनराम्रो
natak\tनाटक
natija\tनतिजा
nau\tनौ
nepal\tनेपाल
nepali\tनेपाली
nepalma\tनेपालमा
nibandha\tनिबन्ध
nijee\tनिजी
nisko\tनिस्क्यो
niskyo\tनिस्क्यो
omg\tओएमजी
paanch\tपाँच
paani\tपानी
paath\tपाठ
paaye\tपाए
pachhi\tपछि
pachi\tपछि
padchan\tपढ्छन्
padchau\tपढ्छौ
padchha\tपढ्छ
padchhau\tपढ्छौ
padchhu\tपढ्छु
padchu\tपढ्छु
padera\tपढेर
padhchhu\tपढ्छु
padhera\tपढेर
padhnu\tपढ्नु
padhxu\tपढ्छु
padhyo\tपढ्यो
padxan\tपढ्छन्
padxau\tपढ्छौ
padxu\tपढ्छु
paera\tपाएर
pahile\tपहिले
paisa\tपैसा
paiyo\tपाइयो
panch\tपाँच
pani\tपनि\tपानी
parcha\tपर्छ
parchha\tपर्छ
pariksha\tपरीक्षा
parikshama\tपरीक्षामा
parinam\tपरिणाम
parnu\tपर्नु
parxa\tपर्छ
paryo\tपर्यो
paseena\tपसिना
pasina\tपसिना
patyar\tपत्यार
pauchhu\tपाउँछु
paunu\tपाउनु
pauxu\tपाउँछु
payena\tपाएन
payera\tपाएर
pheri\tफेरि
plz\tप्लिज
pokhara\tपोखरा
pradesh\tप्रदेश
prashna\tप्रश्न
prasna\tप्रश्न
prasnapatra\tप्रश्नपत्र
purna\tपूर्ण
purnank\tपूर्णाङ्क
purush\tपुरुष
pustak\tपुस्तक
raat\tरात
raftaar\tरफ्तार
raftar\tरफ्तार
rahecha\tरहेछ
rahechha\tरहेछ
rahenchha\tरहेछ
raichha\tरहेछ
raixa\tरहेछ
rajya\tराज्य
ramailo\tरमाइलो
ramri\tराम्री
ramro\tराम्रो
rati\tराति
reply\tरिप्लाई
roti\tरोटी
saal\tसाल
saat\tसात
saathi\tसाथी
sabai\tसबै
sabailai\tसबैलाई
sabda\tशब्द
sadak\tसडक
sae\tसय
sahar\tसहर
sajh\tसाँझ\tसाझ
sakchhu\tसक्छु
sakdina\tसक्दिन
sakiena\tसकिएन
sakinchha\tसकिन्छ
sakiyena\tसकिएन
sakxu\tसक्छु
saley\tसाले
samadhan\tसमाधान
samajik\tसामाजिक
samay\tसमय
samma\tसम्म
sanchai\tसञ्चै
sanga\tसँग
sangai\tसँगै
sare\tसरे\tसारे
sarkar\tसरकार
sarkari\tसरकारी
sarpa\tसर्प
sarpo\tसर्प
sathi\tसाथी
sathiharu\tसाथीहरू
sayaa\tसय
shabda\tशब्द
shiksha\tशिक्षा
shikshak\tशिक्षक
shikshika\tशिक्षिका
shubhaaratri\tशुभरात्रि
shubhakamana\tशुभकामना
shubhaprabhat\tशुभप्रभात
sikchhu\tसिक्छु
sikna\tसिक्न
siksha\tशिक्षा
sikshak\tशिक्षक
sikxu\tसिक्छु
sinka\tसिन्का
sita\tसित
skul\tस्कुल
skulma\tस्कुलमा
suna\tसुन
sunchhu\tसुन्छु
sunnus\tसुन्नुस्
sunxu\tसुन्छु
sutchhu\tसुत्छु
sutnu\tसुत्नु
swagat\tस्वागत
swagatam\tस्वागतम्
tada\tटाढा
tapai\tतपाईं
tapaiharu\tतपाईंहरू
tapaiko\tतपाईंको
tapailai\tतपाईंलाई
tapain\tतपाईं
tara\tतर
tarkari\tतरकारी
teha\tत्यहाँ
tehi\tत्यही
tesai\tत्यसै
tesaile\tत्यसैले
tesari\tत्यसरी
tesko\tत्यसको
teslai\tत्यसलाई
tesle\tत्यसले
teso\tत्यसो
tespachi\tत्यसपछि
testai\tत्यस्तै
testo\tत्यस्तो
teta\tत्यता
teti\tत्यति
tetro\tत्यत्रो
theek\tठीक
thiena\tथिएन
thik\tठीक
thikai\tठीकै
thiyau\tथियौ
thiyo\tथियो
thiyon\tथिएन
thorai\tथोरै
timi\tतिमी
timilai\tतिमीलाई
timro\tतिम्रो
tis\tतीस
tw\tत
tww\tत
tya\tत्यहाँ
tyaha\tत्यहाँ
tyahan\tत्यहाँ
tyasaile\tत्यसैले
tyaspachi\tत्यसपछि
tyasto\tत्यस्तो
tyo\tत्यो
u\tऊ
udaharan\tउदाहरण
unko\tउनको
unlai\tउनलाई
unle\tउनले
upanyas\tउपन्यास
usko\tउसको
uslai\tउसलाई
usle\tउसले
uthnu\tउठ्नु
uthyo\tउठ्यो
uttar\tउत्तर
vaat\tभात
vage\tभागे
vagera\tभागेर
vagyo\tभाग्यो
vai\tभाइ
vaisakyo\tभइसक्यो
vako\tभएको
vakya\tवाक्य
vanchha\tभन्छ
vanchhu\tभन्छु
vanda\tभन्दा
vandai\tभन्दै
vaneko\tभनेको
vanera\tभनेर
vanna\tभन्न
vannu\tभन्नु
vanxa\tभन्छ
vanxan\tभन्छन्
vanxu\tभन्छु
vanya\tभन्या
vanyau\tभन्यौ
vanyo\tभन्यो
vaye\tभए
vayeko\tभएको
vayena\tभएन
vayera\tभएर
vayesi\tभएपछि
vayo\tभयो
vetyo\tभेट्यो
vidyalaya\tविद्यालय
vidyarthi\tविद्यार्थी
vigyan\tविज्ञान
vitra\tभित्र
vlog\tभ्लग
vok\tभोक
vyakaran\tव्याकरण
widyarthi\tविद्यार्थी
xa\tछ
xaina\tछैन
xan\tछन्
xatra\tछात्र
xau\tछौ
xaun\tछौँ
xeu\tछेउ
xu\tछु
yaar\tयार
yaarr\tयार
yaha\tयहाँ
yahan\tयहाँ
yar\tयार
yarr\tयार
yeha\tयहाँ
yehi\tयही
yesai\tयसै
yesaile\tयसैले
yesari\tयसरी
yesko\tयसको
yeslai\tयसलाई
yesle\tयसले
yeso\tयसो
yestai\tयस्तै
yesto\tयस्तो
yeta\tयता
yrr\tयार
banda\tबन्द\tबन्दा
aile\tअहिले
joro\tज्वरो
aagan\tआँगन
sarak\tसडक";

const AKSHAR_CURATED_TSV: &str = "\
rajniti\tराजनीति
raajniti\tराजनीति
gatey\tगते";
