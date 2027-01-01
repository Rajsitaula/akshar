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

//! Development-only word-table engine gated behind `feature = "dev-word-table-engine"`.
//!
//! This engine exists solely to exercise desktop hosts (IBus, future Fcitx5/TSF/IMK)
//! and end-to-end tests while `akshar-core`'s real linguistic subsystems are being
//! merged. It is off by default and must never be enabled in release packaging.

use std::borrow::Cow;
use std::collections::{BTreeMap, BTreeSet};
use std::sync::{Arc, RwLock};
use std::time::Duration;

use akshar_core::traits::{
    OverlayStore, OverlayView, TranslitContext, TransliteratorEngine, UnicodeProcessor,
};
use akshar_core::{
    AksharEngine, CancelCheck, Candidate, CandidateKind, ComposeAction, CoreResult, DeletionPlan,
    EngineSubsystems, OverlayMutation, PersonalWord, PrivacyMode, RomanizedPreference,
    TransliterationMode,
};
use akshar_session::PREETI_HOOK_STR;

use crate::learning::LEARNED_TSV_HEADER;

struct WordEntry {
    roman: &'static str,
    devanagari: &'static [&'static str],
    english_in_mixed: bool,
}

const DEV_WORD_TABLE: &[WordEntry] = &[
    WordEntry {
        roman: "namaste",
        devanagari: &["नमस्ते", "नमस्कार", "नमस्तेजी", "नमस्त", "नमास्ते"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "nepal",
        devanagari: &["नेपाल", "नेपाली", "नेपालमा", "नेपालको", "नेपालका"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "ma",
        devanagari: &["म", "मा", "मलाई", "माया", "मन"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "timi",
        devanagari: &["तिमी", "तिमीलाई", "तिमीले", "तिमीको", "तिम्रो"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "tapai",
        devanagari: &["तपाईं", "तपाई", "तपाईंको", "तपाईंलाई", "तपाईंले"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "ramro",
        devanagari: &["राम्रो", "राम्रा", "राम्री", "राम्रोसँग", "राम्रै"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "khana",
        devanagari: &["खाना", "खान", "खानु", "खान्छु", "खान्छ"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "pani",
        devanagari: &["पानी", "पनि", "पाने", "पनी", "पाना"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "ghar",
        devanagari: &["घर", "घरमा", "घरको", "घरहरू", "घरेलु"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "kathmandu",
        devanagari: &["काठमाडौँ", "काठमाण्डौ"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "dhanyabad",
        devanagari: &["धन्यवाद", "धन्यबाद"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "sanchai",
        devanagari: &["सञ्चै", "सन्चै"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "chha",
        devanagari: &["छ", "छु", "छौ", "छन्", "छैन"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "ho",
        devanagari: &["हो", "होइन", "हौ", "होस्", "हौं"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "mero",
        devanagari: &["मेरो", "मेरा", "मेरी"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "hamro",
        devanagari: &["हाम्रो", "हाम्रा", "हाम्री"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "ka",
        devanagari: &["क", "का", "के", "को", "कि"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "pa",
        devanagari: &["प", "पा", "पनि", "पानी", "पर"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "na",
        devanagari: &["न", "ना", "नेपाल", "नमस्ते", "नाम"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "k",
        devanagari: &["के", "क"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "aaja",
        devanagari: &["आज", "आजको"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "bholi",
        devanagari: &["भोलि", "भोली"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "hijo",
        devanagari: &["हिजो", "हिजोको"],
        english_in_mixed: false,
    },
    WordEntry {
        roman: "hello",
        devanagari: &["हेलो", "ह्यालो"],
        english_in_mixed: true,
    },
    WordEntry {
        roman: "world",
        devanagari: &["वर्ल्ड"],
        english_in_mixed: true,
    },
    WordEntry {
        roman: "linux",
        devanagari: &["लिनक्स"],
        english_in_mixed: true,
    },
    WordEntry {
        roman: "desktop",
        devanagari: &["डेस्कटप"],
        english_in_mixed: true,
    },
    WordEntry {
        roman: "test",
        devanagari: &["टेस्ट"],
        english_in_mixed: true,
    },
];

/// Builds the development-only word-table [`AksharEngine`] with zero artificial latency.
///
/// Only available when compiled with `--features dev-word-table-engine`.
pub fn build_dev_word_table_engine() -> AksharEngine {
    build_dev_word_table_engine_with_delay(Duration::ZERO)
}

/// Builds the development-only word-table [`AksharEngine`] with an optional per-lookup
/// sleep duration for testing slow-engine ordering and bounded commit waits.
pub fn build_dev_word_table_engine_with_delay(delay: Duration) -> AksharEngine {
    let mut sub = EngineSubsystems::stub();
    sub.transliterator = Arc::new(DevWordTableTransliterator { delay });
    sub.unicode = Arc::new(DevUnicodeProcessor);
    sub.overlay = Arc::new(DevOverlayStore::default());
    AksharEngine::with_subsystems(sub)
}

struct DevWordTableTransliterator {
    delay: Duration,
}

impl TransliteratorEngine for DevWordTableTransliterator {
    fn is_bypassed_token(
        &self,
        _token: &str,
        _lexicon: &dyn akshar_core::traits::NepaliLexiconStore,
        _english: Option<&dyn akshar_core::traits::EnglishLexiconStore>,
        _morphology: Option<&dyn akshar_core::traits::MorphologyAnalyzer>,
        _overlay: Option<&dyn OverlayView>,
    ) -> bool {
        false
    }

    fn learning_input_of(
        &self,
        token: &str,
        _lexicon: &dyn akshar_core::traits::NepaliLexiconStore,
        _morphology: Option<&dyn akshar_core::traits::MorphologyAnalyzer>,
        _overlay: Option<&dyn OverlayView>,
    ) -> String {
        token.to_ascii_lowercase()
    }

    fn romanize_devanagari(&self, _word: &str) -> String {
        String::new()
    }

    fn curated_romanized_aliases(&self) -> Vec<String> {
        DEV_WORD_TABLE.iter().map(|e| e.roman.to_owned()).collect()
    }

    fn direct_alias_candidates(&self, lower_roman: &str) -> Option<Vec<String>> {
        DEV_WORD_TABLE
            .iter()
            .find(|e| e.roman == lower_roman)
            .map(|e| e.devanagari.iter().map(|s| (*s).to_owned()).collect())
    }

    fn transliterate(
        &self,
        ctx: &TranslitContext<'_>,
        cancel: Option<CancelCheck<'_>>,
    ) -> CoreResult<Vec<Candidate>> {
        if !self.delay.is_zero() {
            std::thread::sleep(self.delay);
        }
        if let Some(check) = cancel {
            check.check()?;
        }

        let raw = ctx.romanized_word;
        let lower = raw.to_ascii_lowercase();
        let limit = ctx.max_candidates.clamp(1, 16);

        let mut ranked: Vec<(String, f64, bool)> = Vec::new();
        let push_unique =
            |list: &mut Vec<(String, f64, bool)>, text: String, score: f64, verb: bool| {
                if !list.iter().any(|(existing, _, _)| existing == &text) {
                    list.push((text, score, verb));
                }
            };

        if let Some(entry) = DEV_WORD_TABLE.iter().find(|e| e.roman == lower) {
            if entry.english_in_mixed && ctx.mode == TransliterationMode::BilingualMixed {
                push_unique(&mut ranked, raw.to_owned(), 0.98, true);
                for (i, w) in entry.devanagari.iter().enumerate() {
                    push_unique(
                        &mut ranked,
                        (*w).to_owned(),
                        0.85 - (i as f64) * 0.05,
                        false,
                    );
                }
            } else {
                for (i, w) in entry.devanagari.iter().enumerate() {
                    push_unique(
                        &mut ranked,
                        (*w).to_owned(),
                        0.98 - (i as f64) * 0.04,
                        false,
                    );
                }
                push_unique(&mut ranked, raw.to_owned(), 0.20, true);
            }
        } else {
            // Prefix matches from the short development table so incremental typing shows live choices.
            for entry in DEV_WORD_TABLE {
                if entry.roman.starts_with(&lower) && !entry.english_in_mixed {
                    if let Some(first) = entry.devanagari.first() {
                        push_unique(&mut ranked, (*first).to_owned(), 0.82, false);
                    }
                }
            }
            push_unique(&mut ranked, raw.to_owned(), 0.50, true);
        }

        if let Some(overlay) = ctx.overlay {
            ranked.retain(|(w, _, _)| !overlay.is_blocked(w));
            if overlay.prefers_verbatim_roman(&lower) {
                for (w, score, is_verb) in &mut ranked {
                    if *is_verb || w == raw {
                        *score = 1.5;
                    }
                }
            } else {
                for pref in overlay.active_romanized_preferences(&lower) {
                    if let Some((_, score, _)) =
                        ranked.iter_mut().find(|(w, _, _)| w == &pref.target_word)
                    {
                        *score += 0.60;
                    } else {
                        ranked.push((pref.target_word, 1.20, pref.is_verbatim));
                    }
                }
            }
            for (w, score, _) in &mut ranked {
                if overlay.is_correction_suppressed(&lower, w) {
                    *score -= 0.80;
                }
            }
            ranked.sort_by(|a, b| {
                b.1.partial_cmp(&a.1)
                    .unwrap_or(std::cmp::Ordering::Equal)
                    .then_with(|| a.0.cmp(&b.0))
            });
        }

        let mut out: Vec<Candidate> = ranked
            .into_iter()
            .take(limit)
            .enumerate()
            .map(|(idx, (text, score, is_verbatim))| Candidate {
                text,
                secondary_text: None,
                raw_typed_text: Some(raw.to_owned()),
                confidence: score.clamp(0.0, 1.0),
                kind: CandidateKind::Word,
                is_auto_commit: idx == 0,
                is_verbatim,
                is_eligible_for_user_removal: !is_verbatim,
            })
            .collect();

        if lower == "aaja" && out.len() < limit {
            out.push(Candidate {
                text: String::from("२०८३ पुस १७"),
                secondary_text: Some(String::from("date")),
                raw_typed_text: None,
                confidence: 0.70,
                kind: CandidateKind::Date,
                is_auto_commit: false,
                is_verbatim: false,
                is_eligible_for_user_removal: false,
            });
        }

        Ok(out)
    }

    fn devanagari_digits(&self, raw: &str) -> Option<String> {
        if raw.is_empty() || !raw.bytes().all(|b| b.is_ascii_digit()) {
            return None;
        }
        let converted: String = raw
            .chars()
            .filter_map(akshar_session::ascii_digit_to_devanagari)
            .collect();
        Some(converted)
    }

    fn number_digit_form(&self, _devanagari_word: &str) -> Option<String> {
        None
    }

    fn is_number_follower(&self, _devanagari_word: &str) -> bool {
        false
    }

    fn number_followers(&self, _previous_word: &str, _limit: usize) -> Vec<String> {
        Vec::new()
    }

    fn is_protected_number(&self, _word: &str) -> bool {
        false
    }
}

struct DevUnicodeProcessor;

impl UnicodeProcessor for DevUnicodeProcessor {
    fn normalize_devanagari<'a>(&self, text: &'a str) -> Cow<'a, str> {
        Cow::Borrowed(text)
    }

    fn to_preferred_eyelash_ra<'a>(&self, text: &'a str) -> Cow<'a, str> {
        Cow::Borrowed(text)
    }

    fn compose(
        &self,
        _preceding: &str,
        to_insert: &str,
        _preeti_ikar_reorder: bool,
        _preeti_full_mode: bool,
    ) -> CoreResult<ComposeAction> {
        if to_insert == PREETI_HOOK_STR {
            return Ok(ComposeAction {
                delete_utf16_before_cursor: 0,
                insert_text: String::new(),
            });
        }
        Ok(ComposeAction {
            delete_utf16_before_cursor: 0,
            insert_text: to_insert.to_owned(),
        })
    }

    fn chars_to_delete_before_cursor(&self, text_before: &str) -> CoreResult<DeletionPlan> {
        let Some(last) = text_before.chars().next_back() else {
            return Ok(DeletionPlan {
                delete_utf16_before_cursor: None,
            });
        };
        Ok(DeletionPlan {
            delete_utf16_before_cursor: Some(u32::try_from(last.len_utf16()).unwrap_or(1)),
        })
    }

    fn previous_akshara_boundary(&self, _text: &str, cursor_utf16: u32) -> CoreResult<u32> {
        Ok(cursor_utf16.saturating_sub(1))
    }

    fn next_akshara_boundary(&self, _text: &str, cursor_utf16: u32) -> CoreResult<u32> {
        Ok(cursor_utf16.saturating_add(1))
    }
}

#[derive(Default, Clone)]
struct DevOverlayState {
    version: u64,
    blocked: BTreeSet<String>,
    usage: BTreeMap<String, (u32, u64)>,
    usage_seq: u64,
    rejections: BTreeMap<(String, String), u32>,
    roman_prefs: BTreeMap<(String, String), RomanizedPreference>,
}

#[derive(Default)]
struct DevOverlayStore {
    state: RwLock<DevOverlayState>,
}

impl OverlayStore for DevOverlayStore {
    fn snapshot_view(&self) -> Arc<dyn OverlayView> {
        let guard = self.state.read().unwrap_or_else(|e| e.into_inner());
        Arc::new(guard.clone())
    }

    fn apply_mutation(&self, mutation: OverlayMutation) -> CoreResult<bool> {
        let mut s = self.state.write().unwrap_or_else(|e| e.into_inner());
        match mutation {
            OverlayMutation::RecordCommit {
                word,
                previous_word: _,
                privacy,
            } => {
                if privacy != PrivacyMode::Normal || word.trim().is_empty() {
                    return Ok(false);
                }
                if s.blocked.contains(&word) {
                    return Ok(false);
                }
                s.usage_seq += 1;
                let seq = s.usage_seq;
                let entry = s.usage.entry(word).or_insert((0, seq));
                entry.0 = entry.0.saturating_add(1);
                entry.1 = seq;
                s.version += 1;
                Ok(true)
            }
            OverlayMutation::RecordRomanizedPreference {
                roman_input,
                target_word,
                is_verbatim,
                is_auto_committed,
                epoch_day,
                privacy,
            } => {
                if privacy != PrivacyMode::Normal || is_auto_committed {
                    return Ok(false);
                }
                let rk = roman_input.trim().to_ascii_lowercase();
                let target = target_word.trim().to_owned();
                if rk.is_empty() || target.is_empty() || s.blocked.contains(&target) {
                    return Ok(false);
                }
                let key = (rk.clone(), target.clone());
                let pref = s
                    .roman_prefs
                    .entry(key)
                    .or_insert_with(|| RomanizedPreference {
                        roman_key: rk,
                        target_word: target,
                        is_verbatim,
                        accept_count: 0,
                        reject_count: 0,
                        last_used_epoch_day: epoch_day.max(0),
                    });
                pref.accept_count = pref.accept_count.saturating_add(1);
                pref.is_verbatim = is_verbatim;
                pref.last_used_epoch_day = pref.last_used_epoch_day.max(epoch_day.max(0));
                s.version += 1;
                Ok(true)
            }
            OverlayMutation::RecordRejection {
                raw_typed,
                rejected_text,
                epoch_day,
                privacy,
            } => {
                if privacy != PrivacyMode::Normal {
                    return Ok(false);
                }
                let raw = raw_typed.trim().to_ascii_lowercase();
                let rej = rejected_text.trim().to_owned();
                if raw.is_empty() || rej.is_empty() || raw == rej {
                    return Ok(false);
                }
                let count = s.rejections.entry((raw.clone(), rej.clone())).or_insert(0);
                *count = count.saturating_add(1);
                if let Some(pref) = s.roman_prefs.get_mut(&(raw, rej)) {
                    pref.reject_count = pref.reject_count.saturating_add(1);
                    pref.last_used_epoch_day = pref.last_used_epoch_day.max(epoch_day.max(0));
                }
                s.version += 1;
                Ok(true)
            }
            OverlayMutation::BlockWord { word, privacy } => {
                if privacy != PrivacyMode::Normal || word.trim().is_empty() {
                    return Ok(false);
                }
                let w = word.trim().to_owned();
                s.blocked.insert(w.clone());
                s.usage.remove(&w);
                s.roman_prefs.retain(|(_, target), _| target != &w);
                s.version += 1;
                Ok(true)
            }
            OverlayMutation::ClearLearnedHistory => {
                s.usage.clear();
                s.usage_seq = 0;
                s.rejections.clear();
                s.roman_prefs.clear();
                s.version += 1;
                Ok(true)
            }
            OverlayMutation::ImportLearnedTsv(tsv) => {
                let mut changed = false;
                for raw_line in tsv.lines() {
                    let line = raw_line
                        .strip_prefix('\u{FEFF}')
                        .unwrap_or(raw_line)
                        .trim_end_matches('\r');
                    if line.trim().is_empty() || line.trim_start().starts_with('#') {
                        continue;
                    }
                    let cols: Vec<String> =
                        line.split('\t').map(|c| unescape_tsv(c.trim())).collect();
                    match cols[0].as_str() {
                        "blocked" => {
                            if let Some(w) = cols.get(1).filter(|w| !w.is_empty()) {
                                if s.blocked.insert(w.clone()) {
                                    changed = true;
                                }
                            }
                        }
                        "rejection" => {
                            if let (Some(raw), Some(rej)) = (cols.get(1), cols.get(2)) {
                                if !raw.is_empty() && !rej.is_empty() {
                                    let c = cols
                                        .get(3)
                                        .and_then(|v| v.parse::<u32>().ok())
                                        .unwrap_or(1)
                                        .max(1);
                                    let entry = s
                                        .rejections
                                        .entry((raw.to_ascii_lowercase(), rej.clone()))
                                        .or_insert(0);
                                    if c > *entry {
                                        *entry = c;
                                        changed = true;
                                    }
                                }
                            }
                        }
                        "usage" => {
                            if let Some(w) = cols.get(1).filter(|w| !w.is_empty()) {
                                let c =
                                    cols.get(2).and_then(|v| v.parse::<u32>().ok()).unwrap_or(1);
                                let seq =
                                    cols.get(3).and_then(|v| v.parse::<u64>().ok()).unwrap_or(1);
                                let entry = s.usage.entry(w.clone()).or_insert((0, 0));
                                if c > entry.0 || seq > entry.1 {
                                    entry.0 = entry.0.max(c);
                                    entry.1 = entry.1.max(seq);
                                    s.usage_seq = s.usage_seq.max(seq);
                                    changed = true;
                                }
                            }
                        }
                        "roman_pref" => {
                            if let (Some(rk), Some(target)) = (cols.get(1), cols.get(2)) {
                                if !rk.is_empty() && !target.is_empty() {
                                    let is_verb = matches!(
                                        cols.get(3).map(String::as_str),
                                        Some("1" | "true")
                                    );
                                    let acc = cols
                                        .get(4)
                                        .and_then(|v| v.parse::<u32>().ok())
                                        .unwrap_or(1);
                                    let rej = cols
                                        .get(5)
                                        .and_then(|v| v.parse::<u32>().ok())
                                        .unwrap_or(0);
                                    let day = cols
                                        .get(6)
                                        .and_then(|v| v.parse::<i64>().ok())
                                        .unwrap_or(0);
                                    let key = (rk.to_ascii_lowercase(), target.clone());
                                    let entry = s.roman_prefs.entry(key).or_insert_with(|| {
                                        RomanizedPreference {
                                            roman_key: rk.to_ascii_lowercase(),
                                            target_word: target.clone(),
                                            is_verbatim: is_verb,
                                            accept_count: 0,
                                            reject_count: 0,
                                            last_used_epoch_day: 0,
                                        }
                                    });
                                    if acc > entry.accept_count
                                        || rej > entry.reject_count
                                        || day > entry.last_used_epoch_day
                                    {
                                        entry.accept_count = entry.accept_count.max(acc);
                                        entry.reject_count = entry.reject_count.max(rej);
                                        if day >= entry.last_used_epoch_day {
                                            entry.is_verbatim = is_verb;
                                            entry.last_used_epoch_day = day;
                                        }
                                        changed = true;
                                    }
                                }
                            }
                        }
                        _ => {}
                    }
                }
                if changed {
                    s.version += 1;
                }
                Ok(changed)
            }
            OverlayMutation::SyncManualEntries(_)
            | OverlayMutation::AddWord { .. }
            | OverlayMutation::RemoveWord { .. }
            | OverlayMutation::AddShortcut { .. }
            | OverlayMutation::RemoveShortcut { .. }
            | OverlayMutation::RecordConfirmedWord { .. }
            | OverlayMutation::RollbackWordConfirmation { .. }
            | OverlayMutation::UnblockWord { .. }
            | OverlayMutation::ApplyDailyMaintenance { .. }
            | OverlayMutation::ImportFullTsv { .. } => Ok(false),
        }
    }

    fn export_learned_tsv(&self, include_usage_history: bool) -> CoreResult<String> {
        let s = self.state.read().unwrap_or_else(|e| e.into_inner());
        let mut out = String::new();
        out.push_str(LEARNED_TSV_HEADER);
        out.push('\n');
        for w in &s.blocked {
            out.push_str("blocked\t");
            out.push_str(&escape_tsv(w));
            out.push('\n');
        }
        for ((raw, rej), count) in &s.rejections {
            out.push_str("rejection\t");
            out.push_str(&escape_tsv(raw));
            out.push('\t');
            out.push_str(&escape_tsv(rej));
            out.push('\t');
            out.push_str(&count.to_string());
            out.push('\n');
        }
        if include_usage_history {
            for (word, (count, seq)) in &s.usage {
                out.push_str("usage\t");
                out.push_str(&escape_tsv(word));
                out.push('\t');
                out.push_str(&count.to_string());
                out.push('\t');
                out.push_str(&seq.to_string());
                out.push('\n');
            }
        }
        for pref in s.roman_prefs.values() {
            out.push_str("roman_pref\t");
            out.push_str(&escape_tsv(&pref.roman_key));
            out.push('\t');
            out.push_str(&escape_tsv(&pref.target_word));
            out.push('\t');
            out.push(if pref.is_verbatim { '1' } else { '0' });
            out.push('\t');
            out.push_str(&pref.accept_count.to_string());
            out.push('\t');
            out.push_str(&pref.reject_count.to_string());
            out.push('\t');
            out.push_str(&pref.last_used_epoch_day.to_string());
            out.push('\n');
        }
        Ok(out)
    }
}

impl OverlayView for DevOverlayState {
    fn has_active_data(&self) -> bool {
        !self.blocked.is_empty()
            || !self.usage.is_empty()
            || !self.rejections.is_empty()
            || !self.roman_prefs.is_empty()
    }

    fn version(&self) -> u64 {
        self.version
    }

    fn vocabulary_version(&self) -> u64 {
        self.version
    }

    fn is_blocked(&self, word: &str) -> bool {
        self.blocked.contains(word)
    }

    fn is_personal_word(&self, _word: &str) -> bool {
        false
    }

    fn personal_word(&self, _word: &str) -> Option<PersonalWord> {
        None
    }

    fn expansion_for(&self, _token: &str) -> Option<String> {
        None
    }

    fn personal_words_with_prefix(&self, _prefix: &str, _limit: usize) -> Vec<PersonalWord> {
        Vec::new()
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

    fn word_usage_boost(&self, _word: &str) -> f64 {
        0.0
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

    fn active_romanized_preferences(&self, lower_roman: &str) -> Vec<RomanizedPreference> {
        let key = lower_roman.to_ascii_lowercase();
        let mut out: Vec<RomanizedPreference> = self
            .roman_prefs
            .values()
            .filter(|p| {
                p.roman_key == key
                    && p.accept_count >= 2
                    && p.accept_count > p.reject_count
                    && !self.blocked.contains(&p.target_word)
            })
            .cloned()
            .collect();
        out.sort_by(|a, b| {
            b.accept_count
                .saturating_sub(b.reject_count)
                .cmp(&a.accept_count.saturating_sub(a.reject_count))
                .then_with(|| b.last_used_epoch_day.cmp(&a.last_used_epoch_day))
        });
        out
    }

    fn prefers_verbatim_roman(&self, lower_roman: &str) -> bool {
        self.active_romanized_preferences(lower_roman)
            .first()
            .is_some_and(|p| p.is_verbatim)
    }

    fn prefers_nepali_roman(&self, lower_roman: &str) -> bool {
        self.active_romanized_preferences(lower_roman)
            .first()
            .is_some_and(|p| !p.is_verbatim)
    }

    fn apply_romanized_choice(&self, _lower_roman: &str, _scores: &mut [(String, f64)]) {}

    fn rejection_count(&self, raw_typed: &str, target: &str) -> u32 {
        self.rejections
            .get(&(raw_typed.to_ascii_lowercase(), target.to_owned()))
            .copied()
            .unwrap_or(0)
    }

    fn is_correction_suppressed(&self, raw_typed: &str, target: &str) -> bool {
        self.rejection_count(raw_typed, target) >= 1
    }

    fn all_personal_words(&self) -> Vec<PersonalWord> {
        Vec::new()
    }

    fn all_shortcuts(&self) -> Vec<(String, String)> {
        Vec::new()
    }
}

fn escape_tsv(value: &str) -> String {
    let mut out = String::with_capacity(value.len());
    for ch in value.chars() {
        match ch {
            '\\' => out.push_str("\\\\"),
            '\t' => out.push_str("\\t"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            other => out.push(other),
        }
    }
    out
}

fn unescape_tsv(value: &str) -> String {
    let mut out = String::with_capacity(value.len());
    let mut chars = value.chars();
    while let Some(ch) = chars.next() {
        if ch == '\\' {
            match chars.next() {
                Some('t') => out.push('\t'),
                Some('n') => out.push('\n'),
                Some('r') => out.push('\r'),
                Some('\\') => out.push('\\'),
                Some(other) => {
                    out.push('\\');
                    out.push(other);
                }
                None => out.push('\\'),
            }
        } else {
            out.push(ch);
        }
    }
    out
}
