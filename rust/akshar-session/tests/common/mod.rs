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

//! Shared fake desktop host, fake engine, and reference Kotlin-parity UnicodeProcessor
//! used by `akshar-session` integration tests.

#![allow(dead_code)]

use std::borrow::Cow;
use std::collections::BTreeMap;

use akshar_core::traits::UnicodeProcessor;
use akshar_core::{
    AksharEngine, Candidate, CandidateKind, ComposeAction, CoreError, CoreResult, DeletionPlan,
    InputMode, SuggestionRequest, SuggestionResponse, TransliterationMode,
};
use akshar_session::{
    Action, CandidateList, EngineAnswer, EngineRequest, KeyEvent, KeyPhase, LearningAction,
    Modifiers, PhysicalKey, Session, SessionEvent, TypingMode, PREETI_HOOK_CHAR,
};

// -----------------------------------------------------------------------------
// FakeHost: simulates a real desktop editor buffer + candidate popup
// -----------------------------------------------------------------------------

#[derive(Debug, Default)]
pub struct FakeHost {
    pub document: String,
    pub caret_utf16: usize,
    pub preedit: Option<(String, u32)>,
    pub candidates: Option<CandidateList>,
    pub pending_requests: Vec<EngineRequest>,
    pub pending_wait: Option<(u64, u32)>,
    pub learning_log: Vec<LearningAction>,
    pub mode_log: Vec<TypingMode>,
}

impl FakeHost {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn document_text(&self) -> &str {
        &self.document
    }

    pub fn preedit_text(&self) -> Option<&str> {
        self.preedit.as_ref().map(|(s, _)| s.as_str())
    }

    /// Document text with any active preedit spliced visually at the caret.
    pub fn visible_text(&self) -> String {
        let idx = utf16_to_byte_index(&self.document, self.caret_utf16);
        let mut out = String::new();
        out.push_str(&self.document[..idx]);
        if let Some((pre, _)) = &self.preedit {
            out.push_str(pre);
        }
        out.push_str(&self.document[idx..]);
        out
    }

    pub fn text_before_caret(&self) -> &str {
        let idx = utf16_to_byte_index(&self.document, self.caret_utf16);
        &self.document[..idx]
    }

    pub fn text_after_caret(&self) -> &str {
        let idx = utf16_to_byte_index(&self.document, self.caret_utf16);
        &self.document[idx..]
    }

    /// Applies an ordered action list returned from `Session::handle`, asserting
    /// all protocol invariants along the way.
    pub fn apply(&mut self, actions: &[Action], triggering_key: Option<&KeyEvent>) {
        let mut saw_swallow = false;
        let mut saw_pass = false;
        let mut saw_wait = false;
        let had_preedit_before = self.preedit.is_some();
        let had_entered_list_before = self.candidates.as_ref().is_some_and(|c| c.entered);
        let mut saw_commit = false;
        let mut saw_set_preedit = false;

        for action in actions {
            match action {
                Action::SetPreedit { text, caret_utf16 } => {
                    assert!(
                        !text.is_empty(),
                        "SetPreedit must not be empty; use ClearPreedit"
                    );
                    let len16 = text.encode_utf16().count();
                    assert!(
                        (*caret_utf16 as usize) <= len16,
                        "SetPreedit caret_utf16 {} exceeds preedit UTF-16 length {}",
                        caret_utf16,
                        len16
                    );
                    self.preedit = Some((text.clone(), *caret_utf16));
                    saw_set_preedit = true;
                }
                Action::ClearPreedit => {
                    assert!(
                        self.preedit.is_some(),
                        "ClearPreedit emitted when no preedit was active"
                    );
                    self.preedit = None;
                }
                Action::DeleteBeforeCaret(n) => {
                    assert!(
                        self.preedit.is_none(),
                        "DeleteBeforeCaret emitted while preedit is still active"
                    );
                    let n_usize = *n as usize;
                    assert!(
                        n_usize <= self.caret_utf16,
                        "DeleteBeforeCaret({n_usize}) exceeds caret_utf16 ({})",
                        self.caret_utf16
                    );
                    let end = utf16_to_byte_index(&self.document, self.caret_utf16);
                    let start = utf16_to_byte_index(&self.document, self.caret_utf16 - n_usize);
                    self.document.drain(start..end);
                    self.caret_utf16 -= n_usize;
                }
                Action::CommitText(text) => {
                    assert!(
                        self.preedit.is_none(),
                        "CommitText emitted while preedit is still active"
                    );
                    let idx = utf16_to_byte_index(&self.document, self.caret_utf16);
                    self.document.insert_str(idx, text);
                    self.caret_utf16 += text.encode_utf16().count();
                    saw_commit = true;
                }
                Action::ShowCandidates(list) => {
                    assert!(
                        self.candidates.is_none(),
                        "ShowCandidates emitted while candidate list was already visible"
                    );
                    assert!(
                        !list.rows.is_empty() && list.highlighted < list.rows.len(),
                        "ShowCandidates invalid highlight {} for {} rows",
                        list.highlighted,
                        list.rows.len()
                    );
                    self.candidates = Some(list.clone());
                }
                Action::UpdateCandidates(list) => {
                    assert!(
                        self.candidates.is_some(),
                        "UpdateCandidates emitted while candidate list was hidden"
                    );
                    assert!(
                        !list.rows.is_empty() && list.highlighted < list.rows.len(),
                        "UpdateCandidates invalid highlight {} for {} rows",
                        list.highlighted,
                        list.rows.len()
                    );
                    self.candidates = Some(list.clone());
                }
                Action::HideCandidates => {
                    assert!(
                        self.candidates.is_some(),
                        "HideCandidates emitted while candidate list was already hidden"
                    );
                    self.candidates = None;
                }
                Action::RequestEngine(req) => {
                    self.pending_requests.push(req.clone());
                }
                Action::WaitForEngine {
                    generation,
                    timeout_ms,
                } => {
                    assert!(!saw_wait, "multiple WaitForEngine actions in one turn");
                    saw_wait = true;
                    self.pending_wait = Some((*generation, *timeout_ms));
                }
                Action::SwallowKey => {
                    assert!(!saw_swallow, "multiple SwallowKey actions in one turn");
                    saw_swallow = true;
                }
                Action::PassThroughKey => {
                    assert!(!saw_pass, "multiple PassThroughKey actions in one turn");
                    saw_pass = true;
                    if let Some(key) = triggering_key {
                        self.apply_passthrough_key(key);
                    }
                }
                Action::Learn(l) => {
                    self.learning_log.push(l.clone());
                }
                Action::ModeChanged(mode) => {
                    self.mode_log.push(*mode);
                }
            }
        }

        // Key disposition invariants.
        assert!(
            !(saw_swallow && saw_pass),
            "SwallowKey and PassThroughKey must never both be emitted"
        );
        assert!(
            !(saw_wait && (saw_swallow || saw_pass)),
            "WaitForEngine must not be combined with SwallowKey or PassThroughKey"
        );
        if triggering_key.is_some() {
            assert!(
                saw_swallow || saw_pass || saw_wait,
                "Every KeyEvent must yield exactly one of SwallowKey, PassThroughKey, or WaitForEngine"
            );
        }
        // Pass-on and write never together when idle without an active preedit or entered list.
        if saw_pass && !had_preedit_before && !had_entered_list_before {
            assert!(
                !saw_commit && !saw_set_preedit,
                "PassThroughKey must never be combined with CommitText or SetPreedit when idle"
            );
        }
    }

    /// Simulates the target desktop application processing a passed-through key.
    fn apply_passthrough_key(&mut self, key: &KeyEvent) {
        if key.phase != KeyPhase::Press {
            return;
        }
        if key.physical.is_modifier() || key.modifiers.has_shortcut() || key.is_dead_key {
            return;
        }
        match key.physical {
            PhysicalKey::Space => self.insert_at_caret(" "),
            PhysicalKey::Enter | PhysicalKey::NumpadEnter => self.insert_at_caret("\n"),
            PhysicalKey::Tab => self.insert_at_caret("\t"),
            PhysicalKey::Backspace => {
                if self.caret_utf16 > 0 {
                    // Delete one Unicode scalar value (mimicking simple editor deletion).
                    let end = utf16_to_byte_index(&self.document, self.caret_utf16);
                    if let Some(ch) = self.document[..end].chars().next_back() {
                        let start = end - ch.len_utf8();
                        self.document.drain(start..end);
                        self.caret_utf16 -= ch.len_utf16();
                    }
                }
            }
            PhysicalKey::ArrowLeft => {
                if self.caret_utf16 > 0 {
                    let end = utf16_to_byte_index(&self.document, self.caret_utf16);
                    if let Some(ch) = self.document[..end].chars().next_back() {
                        self.caret_utf16 -= ch.len_utf16();
                    }
                }
            }
            PhysicalKey::ArrowRight => {
                let total = self.document.encode_utf16().count();
                if self.caret_utf16 < total {
                    let idx = utf16_to_byte_index(&self.document, self.caret_utf16);
                    if let Some(ch) = self.document[idx..].chars().next() {
                        self.caret_utf16 += ch.len_utf16();
                    }
                }
            }
            PhysicalKey::Home => {
                self.caret_utf16 = 0;
            }
            PhysicalKey::End => {
                self.caret_utf16 = self.document.encode_utf16().count();
            }
            _ => {
                if let Some(text) = &key.text {
                    if !text.is_empty() {
                        self.insert_at_caret(text);
                    }
                } else if let Some(d) = key.physical.numpad_digit(key.modifiers.num_lock) {
                    let mut buf = [0u8; 4];
                    self.insert_at_caret(d.encode_utf8(&mut buf));
                }
            }
        }
    }

    fn insert_at_caret(&mut self, text: &str) {
        let idx = utf16_to_byte_index(&self.document, self.caret_utf16);
        self.document.insert_str(idx, text);
        self.caret_utf16 += text.encode_utf16().count();
    }

    /// Sends a key press + answers any engine request synchronously using `engine`.
    pub fn press_sync(&mut self, session: &mut Session, engine: &FakeEngine, key: KeyEvent) {
        let actions = session.handle(SessionEvent::Key(key.clone()));
        self.apply(&actions, Some(&key));
        self.drain_engine_sync(session, engine, Some(&key));
    }

    /// Sends a key press + release synchronously using `engine`.
    pub fn tap_sync(&mut self, session: &mut Session, engine: &FakeEngine, key: KeyEvent) {
        let release = KeyEvent::release(key.physical, key.modifiers);
        self.press_sync(session, engine, key);
        let rel_actions = session.handle(SessionEvent::Key(release.clone()));
        self.apply(&rel_actions, Some(&release));
    }

    /// Resolves all queued `RequestEngine` and `WaitForEngine` synchronously.
    pub fn drain_engine_sync(
        &mut self,
        session: &mut Session,
        engine: &FakeEngine,
        trigger_key: Option<&KeyEvent>,
    ) {
        while !self.pending_requests.is_empty() {
            let req = self.pending_requests.remove(0);
            let answer = engine.answer(&req);
            let wait_key = if self
                .pending_wait
                .is_some_and(|(gen, _)| gen == answer.generation)
            {
                self.pending_wait = None;
                trigger_key
            } else {
                None
            };
            let actions = session.handle(SessionEvent::EngineAnswer(answer));
            self.apply(&actions, wait_key);
        }
    }
}

fn utf16_to_byte_index(s: &str, utf16_offset: usize) -> usize {
    let mut u16_pos = 0;
    for (byte_idx, ch) in s.char_indices() {
        if u16_pos == utf16_offset {
            return byte_idx;
        }
        u16_pos += ch.len_utf16();
    }
    assert_eq!(
        u16_pos, utf16_offset,
        "UTF-16 offset {utf16_offset} landed inside surrogate pair or out of bounds"
    );
    s.len()
}

// -----------------------------------------------------------------------------
// FakeEngine: controllable mock engine (+ real AksharEngine::stub() mode)
// -----------------------------------------------------------------------------

#[derive(Clone, Copy, PartialEq, Eq)]
pub enum FakeEngineMode {
    Normal,
    StubUnsupported,
    AlwaysError,
}

pub struct FakeEngine {
    pub mode: FakeEngineMode,
    pub roman_table: BTreeMap<String, Vec<Candidate>>,
    pub smart_phrases: BTreeMap<String, String>,
    pub next_words: BTreeMap<String, Vec<String>>,
    pub direct_completions: BTreeMap<String, Vec<String>>,
    stub: AksharEngine,
}

impl Default for FakeEngine {
    fn default() -> Self {
        Self::new()
    }
}

impl FakeEngine {
    pub fn new() -> Self {
        let mut roman_table = BTreeMap::new();
        roman_table.insert(
            "namaste".to_owned(),
            vec![
                word_cand("नमस्ते", true, false),
                word_cand("नमस्कार", false, false),
                word_cand("नमश्ते", false, false),
            ],
        );
        roman_table.insert(
            "namast".to_owned(),
            vec![
                word_cand("नमस्त्", true, false),
                word_cand("नमस्ते", false, false),
            ],
        );
        roman_table.insert(
            "nepal".to_owned(),
            vec![
                word_cand("नेपाल", true, false),
                word_cand("नेपाली", false, false),
            ],
        );
        roman_table.insert(
            "pani".to_owned(),
            vec![
                word_cand("पनि", true, false),
                word_cand("पानी", false, false),
                word_cand("पाणी", false, false),
                word_cand("पनी", false, false),
                word_cand("पानि", false, false),
                word_cand("पनि।", false, false),
            ],
        );
        roman_table.insert(
            "ghar".to_owned(),
            vec![
                word_cand("घर", true, false),
                word_cand("घरमा", false, false),
            ],
        );
        roman_table.insert(
            "aaja".to_owned(),
            vec![
                word_cand("आज", true, false),
                Candidate {
                    text: "२०८३ पुस १७".to_owned(),
                    secondary_text: None,
                    raw_typed_text: None,
                    confidence: 0.9,
                    kind: CandidateKind::Date,
                    is_auto_commit: false,
                    is_verbatim: false,
                    is_eligible_for_user_removal: false,
                },
                word_cand("आजा", false, false),
            ],
        );
        roman_table.insert(
            "ma".to_owned(),
            vec![word_cand("म", true, false), word_cand("मा", false, false)],
        );
        roman_table.insert(
            "mero".to_owned(),
            vec![
                word_cand("मेरो", true, false),
                word_cand("मेरा", false, false),
            ],
        );
        roman_table.insert("thegana".to_owned(), vec![word_cand("ठेगाना", true, false)]);

        let mut smart_phrases = BTreeMap::new();
        smart_phrases.insert("addr".to_owned(), "काठमाडौं, नेपाल".to_owned());
        smart_phrases.insert("thegana".to_owned(), "ललितपुर, नेपाल".to_owned());

        let mut next_words = BTreeMap::new();
        next_words.insert(
            "नमस्ते".to_owned(),
            vec!["हजुर".to_owned(), "छ".to_owned(), "सर".to_owned()],
        );
        next_words.insert(
            "मेरो".to_owned(),
            vec!["नाम".to_owned(), "घर".to_owned(), "देश".to_owned()],
        );

        let mut direct_completions = BTreeMap::new();
        direct_completions.insert(
            "नेपा".to_owned(),
            vec!["नेपाल".to_owned(), "नेपाली".to_owned()],
        );

        Self {
            mode: FakeEngineMode::Normal,
            roman_table,
            smart_phrases,
            next_words,
            direct_completions,
            stub: AksharEngine::stub(),
        }
    }

    pub fn unsupported_stub() -> Self {
        let mut engine = Self::new();
        engine.mode = FakeEngineMode::StubUnsupported;
        engine
    }

    pub fn answer(&self, req: &EngineRequest) -> EngineAnswer {
        match self.mode {
            FakeEngineMode::StubUnsupported => EngineAnswer {
                generation: req.generation,
                result: self.stub.suggest(&req.request, None),
            },
            FakeEngineMode::AlwaysError => EngineAnswer {
                generation: req.generation,
                result: Err(CoreError::Internal("simulated engine failure")),
            },
            FakeEngineMode::Normal => EngineAnswer {
                generation: req.generation,
                result: Ok(self.suggest(&req.request)),
            },
        }
    }

    fn suggest(&self, req: &SuggestionRequest) -> SuggestionResponse {
        let limit = usize::from(req.max_candidates.clamp(1, 16));
        let mut candidates = Vec::new();
        let mut smart_phrase_replace_utf16 = 0u32;

        match req.mode {
            InputMode::RomanizedNepali => {
                if req.composing.is_empty() {
                    if let Some(prev) = req.previous_word.as_deref() {
                        if let Some(nexts) = self.next_words.get(prev) {
                            for w in nexts.iter().take(limit) {
                                candidates.push(word_cand(w, false, false));
                            }
                        }
                    }
                } else {
                    let lower = req.composing.to_ascii_lowercase();
                    if lower == "office" {
                        if req.field.transliteration_mode == TransliterationMode::BilingualMixed {
                            candidates.push(word_cand("office", true, true));
                            candidates.push(word_cand("अफिस", false, false));
                        } else {
                            candidates.push(word_cand("अफिस", true, false));
                            candidates.push(word_cand("office", false, true));
                        }
                    } else if let Some(list) = self.roman_table.get(&lower) {
                        candidates.extend(list.iter().cloned());
                    } else {
                        // Deterministic transliteration stand-in for any unseen Roman token.
                        let synth = format!("ने_{}", req.composing);
                        candidates.push(word_cand(&synth, true, false));
                        candidates.push(word_cand(&req.composing, false, true));
                    }

                    if let Some(phrase) = self.smart_phrases.get(&lower) {
                        smart_phrase_replace_utf16 =
                            u32::try_from(req.composing.encode_utf16().count()).unwrap_or(0);
                        candidates.insert(
                            0,
                            Candidate {
                                text: phrase.clone(),
                                secondary_text: Some(req.composing.clone()),
                                raw_typed_text: None,
                                confidence: 1.0,
                                kind: CandidateKind::SmartPhrase,
                                is_auto_commit: false,
                                is_verbatim: false,
                                is_eligible_for_user_removal: false,
                            },
                        );
                    }
                }
            }
            InputMode::DevanagariDirect => {
                if let Some(list) = self.direct_completions.get(&req.composing) {
                    for w in list {
                        candidates.push(word_cand(w, false, false));
                    }
                }
            }
            InputMode::EnglishLatin => {}
        }

        candidates.truncate(limit);
        let auto_commit_index = candidates
            .iter()
            .position(|c| c.is_auto_commit)
            .and_then(|i| u8::try_from(i).ok());

        SuggestionResponse {
            candidates,
            auto_commit_index,
            smart_phrase_replace_utf16,
            generation: req.generation,
        }
    }
}

pub fn word_cand(text: &str, auto: bool, verbatim: bool) -> Candidate {
    Candidate {
        text: text.to_owned(),
        secondary_text: None,
        raw_typed_text: None,
        confidence: if auto { 0.95 } else { 0.7 },
        kind: CandidateKind::Word,
        is_auto_commit: auto,
        is_verbatim: verbatim,
        is_eligible_for_user_removal: true,
    }
}

pub fn key_char(ch: char) -> KeyEvent {
    let (physical, shift) =
        PhysicalKey::from_us_qwerty(ch).unwrap_or((PhysicalKey::Other(0), false));
    let mut text = String::new();
    text.push(ch);
    KeyEvent::press(
        physical,
        Some(&text),
        if shift {
            Modifiers::SHIFT
        } else {
            Modifiers::NONE
        },
    )
}

// -----------------------------------------------------------------------------
// TestUnicodeProcessor: Kotlin-parity DevanagariUnicodeComposer + DeletionEngine
// Used strictly in tests while akshar-core::translit is ported in parallel.
// -----------------------------------------------------------------------------

pub struct TestUnicodeProcessor;

const NUKTA: char = '\u{093C}';
const VOWEL_SIGN_I: char = '\u{093F}';
const VIRAMA: char = '\u{094D}';
const ZWJ: char = '\u{200D}';
const ZWNJ: char = '\u{200C}';

fn is_devanagari(c: char) -> bool {
    matches!(c, '\u{0900}'..='\u{097F}' | '\u{A8E0}'..='\u{A8FF}')
}

fn is_consonant(c: char) -> bool {
    matches!(c, '\u{0915}'..='\u{0939}' | '\u{0958}'..='\u{095F}' | '\u{0979}'..='\u{097F}')
}

fn is_dependent_vowel(c: char) -> bool {
    matches!(
        c,
        '\u{093A}'
            | '\u{093B}'
            | '\u{093E}'..='\u{094C}'
            | '\u{094E}'
            | '\u{094F}'
            | '\u{0955}'..='\u{0957}'
            | '\u{0962}'
            | '\u{0963}'
    )
}

fn is_vowel_modifier(c: char) -> bool {
    matches!(c, '\u{0900}'..='\u{0903}')
}

fn is_vedic_mark(c: char) -> bool {
    matches!(c, '\u{0951}'..='\u{0954}' | '\u{A8E0}'..='\u{A8F1}')
}

fn is_combining_mark(c: char) -> bool {
    is_vowel_modifier(c) || c == NUKTA || is_dependent_vowel(c) || c == VIRAMA || is_vedic_mark(c)
}

fn is_joiner(c: char) -> bool {
    c == ZWJ || c == ZWNJ
}

fn mark_rank(c: char) -> u8 {
    if c == NUKTA {
        0
    } else if c == VIRAMA || is_dependent_vowel(c) {
        1
    } else if is_vowel_modifier(c) {
        2
    } else if is_vedic_mark(c) {
        3
    } else {
        1
    }
}

fn nukta_decomposition(c: char) -> Option<char> {
    Some(match c {
        '\u{0929}' => '\u{0928}',
        '\u{0931}' => '\u{0930}',
        '\u{0934}' => '\u{0933}',
        '\u{0958}' => '\u{0915}',
        '\u{0959}' => '\u{0916}',
        '\u{095A}' => '\u{0917}',
        '\u{095B}' => '\u{091C}',
        '\u{095C}' => '\u{0921}',
        '\u{095D}' => '\u{0922}',
        '\u{095E}' => '\u{092B}',
        '\u{095F}' => '\u{092F}',
        _ => return None,
    })
}

fn nukta_composition(c: char) -> Option<char> {
    Some(match c {
        '\u{0928}' => '\u{0929}',
        '\u{0930}' => '\u{0931}',
        '\u{0933}' => '\u{0934}',
        _ => return None,
    })
}

fn normalize_deva(text: &str) -> String {
    let mut decomposed = Vec::with_capacity(text.chars().count() + 4);
    for c in text.chars() {
        if let Some(base) = nukta_decomposition(c) {
            decomposed.push(base);
            decomposed.push(NUKTA);
        } else {
            decomposed.push(c);
        }
    }
    let mut i = 0;
    while i < decomposed.len() {
        if is_combining_mark(decomposed[i]) {
            let mut j = i;
            while j < decomposed.len() && is_combining_mark(decomposed[j]) {
                j += 1;
            }
            if j - i > 1 {
                for a in (i + 1)..j {
                    let c = decomposed[a];
                    let r = mark_rank(c);
                    let mut b = a;
                    while b > i && mark_rank(decomposed[b - 1]) > r {
                        decomposed[b] = decomposed[b - 1];
                        b -= 1;
                    }
                    decomposed[b] = c;
                }
            }
            i = j;
        } else {
            i += 1;
        }
    }
    let mut out = String::with_capacity(text.len() + 4);
    let mut k = 0;
    while k < decomposed.len() {
        let c = decomposed[k];
        if k + 1 < decomposed.len() && decomposed[k + 1] == NUKTA {
            if let Some(composed) = nukta_composition(c) {
                out.push(composed);
                k += 2;
                continue;
            }
        }
        out.push(c);
        k += 1;
    }
    out
}

fn is_attachable_base(chars: &[char], idx: usize) -> bool {
    if idx >= chars.len() {
        return false;
    }
    let c = chars[idx];
    if is_consonant(c) {
        return true;
    }
    c == NUKTA && idx >= 1 && is_consonant(chars[idx - 1])
}

fn is_consonant_cluster(s: &str) -> bool {
    let chars: Vec<char> = s.chars().collect();
    let mut i = 0;
    if i >= chars.len() || !is_consonant(chars[i]) {
        return false;
    }
    i += 1;
    while i < chars.len() {
        let c = chars[i];
        if c == NUKTA && is_consonant(chars[i - 1]) {
            i += 1;
        } else if c == VIRAMA {
            i += 1;
            if i < chars.len() && (chars[i] == ZWJ || chars[i] == ZWNJ) {
                i += 1;
            }
            if i < chars.len() {
                if !is_consonant(chars[i]) {
                    return false;
                }
                i += 1;
            }
        } else {
            return false;
        }
    }
    true
}

fn ends_with_virama(chars: &[char], preeti: bool) -> bool {
    let Some(&last) = chars.last() else {
        return false;
    };
    if last == VIRAMA {
        return true;
    }
    preeti && last == VOWEL_SIGN_I && chars.len() >= 2 && chars[chars.len() - 2] == VIRAMA
}

fn compose_preeti_hook(preceding: &[char]) -> ComposeAction {
    let len = preceding.len();
    if len == 0 {
        return ComposeAction {
            delete_utf16_before_cursor: 0,
            insert_text: String::new(),
        };
    }
    let mut base_end = len;
    while base_end > 0 && is_dependent_vowel(preceding[base_end - 1]) {
        base_end -= 1;
    }
    let trailing: String = preceding[base_end..].iter().collect();
    let trailing_u16 = u32::try_from(trailing.encode_utf16().count()).unwrap_or(0);
    if base_end == 0 {
        return ComposeAction {
            delete_utf16_before_cursor: 0,
            insert_text: String::new(),
        };
    }
    if base_end >= 3 {
        let last3: String = preceding[(base_end - 3)..base_end].iter().collect();
        let rep = match last3.as_str() {
            "\u{0924}\u{094D}\u{0930}" => Some("\u{0915}\u{094D}\u{0930}"),
            "\u{0924}\u{094D}\u{0924}" => Some("\u{0915}\u{094D}\u{0924}"),
            _ => None,
        };
        if let Some(r) = rep {
            return ComposeAction {
                delete_utf16_before_cursor: 3 + trailing_u16,
                insert_text: format!("{r}{trailing}"),
            };
        }
    }
    if base_end >= 2 && preceding[base_end - 1] == VIRAMA {
        let rep = match preceding[base_end - 2] {
            '\u{092A}' => Some("\u{092B}\u{094D}"),
            '\u{092D}' => Some("\u{091D}\u{094D}"),
            _ => None,
        };
        if let Some(r) = rep {
            return ComposeAction {
                delete_utf16_before_cursor: 2 + trailing_u16,
                insert_text: format!("{r}{trailing}"),
            };
        }
    }
    let rep = match preceding[base_end - 1] {
        '\u{092A}' => Some("\u{092B}"),
        '\u{092D}' => Some("\u{091D}"),
        '\u{0909}' => Some("\u{090A}"),
        _ => None,
    };
    if let Some(r) = rep {
        return ComposeAction {
            delete_utf16_before_cursor: 1 + trailing_u16,
            insert_text: format!("{r}{trailing}"),
        };
    }
    ComposeAction {
        delete_utf16_before_cursor: 0,
        insert_text: String::new(),
    }
}

fn compose_preeti_full(preceding: &[char], to_insert: &str) -> Option<ComposeAction> {
    let len = preceding.len();
    if len == 0 {
        return None;
    }
    let last = preceding[len - 1];
    if to_insert == "\u{093E}" {
        if last == VIRAMA && len >= 2 && is_attachable_base(preceding, len - 2) {
            return Some(ComposeAction {
                delete_utf16_before_cursor: 1,
                insert_text: String::new(),
            });
        }
        if last == VOWEL_SIGN_I
            && len >= 3
            && preceding[len - 2] == VIRAMA
            && is_attachable_base(preceding, len - 3)
        {
            return Some(ComposeAction {
                delete_utf16_before_cursor: 2,
                insert_text: VOWEL_SIGN_I.to_string(),
            });
        }
        return match last {
            '\u{0905}' => Some(ComposeAction {
                delete_utf16_before_cursor: 1,
                insert_text: "\u{0906}".to_owned(),
            }),
            '\u{0947}' => Some(ComposeAction {
                delete_utf16_before_cursor: 1,
                insert_text: "\u{094B}".to_owned(),
            }),
            '\u{0948}' => Some(ComposeAction {
                delete_utf16_before_cursor: 1,
                insert_text: "\u{094C}".to_owned(),
            }),
            _ => None,
        };
    }
    if to_insert == "\u{0947}" {
        return match last {
            '\u{0906}' => Some(ComposeAction {
                delete_utf16_before_cursor: 1,
                insert_text: "\u{0913}".to_owned(),
            }),
            '\u{090F}' => Some(ComposeAction {
                delete_utf16_before_cursor: 1,
                insert_text: "\u{0910}".to_owned(),
            }),
            '\u{093E}' => Some(ComposeAction {
                delete_utf16_before_cursor: 1,
                insert_text: "\u{094B}".to_owned(),
            }),
            _ => None,
        };
    }
    if to_insert == "\u{0948}" {
        return match last {
            '\u{0906}' => Some(ComposeAction {
                delete_utf16_before_cursor: 1,
                insert_text: "\u{0914}".to_owned(),
            }),
            '\u{093E}' => Some(ComposeAction {
                delete_utf16_before_cursor: 1,
                insert_text: "\u{094C}".to_owned(),
            }),
            _ => None,
        };
    }
    if to_insert == "\u{0964}" && last == '\u{0964}' {
        return Some(ComposeAction {
            delete_utf16_before_cursor: 1,
            insert_text: "\u{0965}".to_owned(),
        });
    }
    if to_insert == "\u{0930}\u{094D}" {
        if last == '\u{0907}' {
            return Some(ComposeAction {
                delete_utf16_before_cursor: 1,
                insert_text: "\u{0908}".to_owned(),
            });
        }
        let mut pos = len;
        while pos > 0 && is_combining_mark(preceding[pos - 1]) {
            if preceding[pos - 1] == VIRAMA && pos == len {
                return None;
            }
            pos -= 1;
        }
        if pos == 0 || !is_consonant(preceding[pos - 1]) {
            return None;
        }
        let mut cluster_start = pos - 1;
        while cluster_start >= 2 && preceding[cluster_start - 1] == VIRAMA {
            let prev_idx = if preceding[cluster_start - 2] == NUKTA && cluster_start >= 3 {
                cluster_start - 3
            } else {
                cluster_start - 2
            };
            if !is_consonant(preceding[prev_idx]) {
                break;
            }
            if preceding[prev_idx] == '\u{0930}' && prev_idx == cluster_start - 2 {
                break;
            }
            cluster_start = prev_idx;
        }
        let syllable: String = preceding[cluster_start..].iter().collect();
        let syl_u16 = u32::try_from(syllable.encode_utf16().count()).unwrap_or(0);
        return Some(ComposeAction {
            delete_utf16_before_cursor: syl_u16,
            insert_text: format!("\u{0930}\u{094D}{syllable}"),
        });
    }
    None
}

fn compose_preeti(
    preceding: &[char],
    insert: &str,
    pending_after_marks: bool,
) -> Option<ComposeAction> {
    let len = preceding.len();
    let last = preceding.last().copied();

    if last == Some(VOWEL_SIGN_I) && is_consonant_cluster(insert) {
        let before_ikar = if len >= 2 {
            Some(preceding[len - 2])
        } else {
            None
        };
        if before_ikar.is_none() || !is_attachable_base(preceding, len - 2) {
            let remove_marker =
                before_ikar == Some(ZWNJ) && !(len >= 3 && preceding[len - 3] == VIRAMA);
            return Some(ComposeAction {
                delete_utf16_before_cursor: if remove_marker { 2 } else { 1 },
                insert_text: format!("{insert}{VOWEL_SIGN_I}"),
            });
        }
        return None;
    }

    if last == Some(VOWEL_SIGN_I)
        && insert.starts_with(VIRAMA)
        && len >= 2
        && is_attachable_base(preceding, len - 2)
    {
        return Some(ComposeAction {
            delete_utf16_before_cursor: 1,
            insert_text: format!("{insert}{VOWEL_SIGN_I}"),
        });
    }

    if insert == "\u{093F}" && len >= 1 {
        let hold_pending = is_attachable_base(preceding, len - 1)
            || (pending_after_marks
                && last.is_some_and(|c| is_dependent_vowel(c) || is_vowel_modifier(c)));
        if hold_pending {
            return Some(ComposeAction {
                delete_utf16_before_cursor: 0,
                insert_text: format!("{ZWNJ}{VOWEL_SIGN_I}"),
            });
        }
    }
    None
}

fn compose_canonical(preceding: &[char], insert: &str) -> ComposeAction {
    let first_insert = insert.chars().next().unwrap();
    let tail_start = if is_combining_mark(first_insert) {
        let mut i = preceding.len();
        while i > 0 && is_combining_mark(preceding[i - 1]) {
            i -= 1;
        }
        i.saturating_sub(1)
    } else {
        preceding.len()
    };
    let tail: String = preceding[tail_start..].iter().collect();
    let combined = format!("{tail}{insert}");
    let normalized = normalize_deva(&combined);
    if normalized == combined {
        return ComposeAction {
            delete_utf16_before_cursor: 0,
            insert_text: insert.to_owned(),
        };
    }
    let tail_u16: Vec<u16> = tail.encode_utf16().collect();
    let norm_u16: Vec<u16> = normalized.encode_utf16().collect();
    let mut p = 0;
    let max = tail_u16.len().min(norm_u16.len());
    while p < max && tail_u16[p] == norm_u16[p] {
        p += 1;
    }
    let suffix = String::from_utf16_lossy(&norm_u16[p..]);
    ComposeAction {
        delete_utf16_before_cursor: u32::try_from(tail_u16.len() - p).unwrap_or(0),
        insert_text: suffix,
    }
}

impl UnicodeProcessor for TestUnicodeProcessor {
    fn normalize_devanagari<'a>(&self, text: &'a str) -> Cow<'a, str> {
        let norm = normalize_deva(text);
        if norm == text {
            Cow::Borrowed(text)
        } else {
            Cow::Owned(norm)
        }
    }

    fn to_preferred_eyelash_ra<'a>(&self, text: &'a str) -> Cow<'a, str> {
        if text.contains('\u{0931}') {
            Cow::Owned(text.replace("\u{0931}\u{094D}", "\u{0930}\u{094D}\u{200D}"))
        } else {
            Cow::Borrowed(text)
        }
    }

    fn compose(
        &self,
        preceding: &str,
        to_insert: &str,
        preeti_ikar_reorder: bool,
        preeti_full_mode: bool,
    ) -> CoreResult<ComposeAction> {
        if to_insert.is_empty() {
            return Ok(ComposeAction {
                delete_utf16_before_cursor: 0,
                insert_text: String::new(),
            });
        }
        let prec_chars: Vec<char> = preceding.chars().collect();
        let effective_preeti = preeti_ikar_reorder || preeti_full_mode;

        if to_insert.len() == PREETI_HOOK_CHAR.len_utf8() && to_insert.starts_with(PREETI_HOOK_CHAR)
        {
            return Ok(if preeti_full_mode {
                compose_preeti_hook(&prec_chars)
            } else {
                ComposeAction {
                    delete_utf16_before_cursor: 0,
                    insert_text: String::new(),
                }
            });
        }

        if preeti_full_mode {
            if let Some(act) = compose_preeti_full(&prec_chars, to_insert) {
                return Ok(act);
            }
        }

        let mut insert = to_insert;
        if insert.starts_with(VIRAMA) && ends_with_virama(&prec_chars, effective_preeti) {
            insert = &insert[VIRAMA.len_utf8()..];
            if insert.is_empty() {
                return Ok(ComposeAction {
                    delete_utf16_before_cursor: 0,
                    insert_text: String::new(),
                });
            }
        }

        if effective_preeti {
            if let Some(act) = compose_preeti(&prec_chars, insert, preeti_full_mode) {
                return Ok(act);
            }
        }

        Ok(compose_canonical(&prec_chars, insert))
    }

    fn chars_to_delete_before_cursor(&self, text_before: &str) -> CoreResult<DeletionPlan> {
        let chars: Vec<char> = text_before.chars().collect();
        let len = chars.len();
        if len == 0 {
            return Ok(DeletionPlan {
                delete_utf16_before_cursor: Some(0),
            });
        }
        let last = chars[len - 1];
        if is_joiner(last) {
            return Ok(DeletionPlan {
                delete_utf16_before_cursor: if len >= 2 && chars[len - 2] == VIRAMA {
                    Some(2)
                } else {
                    None
                },
            });
        }
        if !is_devanagari(last) {
            return Ok(DeletionPlan {
                delete_utf16_before_cursor: None,
            });
        }
        if last == VOWEL_SIGN_I && len >= 3 && chars[len - 2] == ZWNJ && chars[len - 3] != VIRAMA {
            return Ok(DeletionPlan {
                delete_utf16_before_cursor: Some(2),
            });
        }
        Ok(DeletionPlan {
            delete_utf16_before_cursor: Some(1),
        })
    }

    fn previous_akshara_boundary(&self, _text: &str, _cursor_utf16: u32) -> CoreResult<u32> {
        Err(CoreError::unsupported("test", "previous_akshara_boundary"))
    }

    fn next_akshara_boundary(&self, _text: &str, _cursor_utf16: u32) -> CoreResult<u32> {
        Err(CoreError::unsupported("test", "next_akshara_boundary"))
    }
}
