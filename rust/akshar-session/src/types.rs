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

//! Input events, settings, candidate list, and output actions for [`crate::Session`].
//!
//! Every type capable of holding typed text, suggestions, or surrounding document
//! text implements a custom [`fmt::Debug`] that redacts all text content.

use std::fmt;

use akshar_core::{
    CandidateKind, CoreResult, OverlayMutation, PrivacyMode, SuggestionRequest, SuggestionResponse,
};

use crate::direct::DirectLayout;
use crate::keys::{KeyEvent, Shortcut};

/// Active desktop typing mode.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
pub enum TypingMode {
    /// Romanized Nepali where English words stay English (default).
    #[default]
    RomanizedMixed,
    /// Romanized Nepali where every word transliterates to Nepali.
    RomanizedNepaliOnly,
    /// Direct Devanagari layout mapped by physical key position.
    Direct(DirectLayout),
    /// English passthrough: every key except the mode-switch shortcut passes untouched.
    English,
}

impl TypingMode {
    /// True for any Romanized Nepali mode.
    pub const fn is_romanized(self) -> bool {
        matches!(self, Self::RomanizedMixed | Self::RomanizedNepaliOnly)
    }

    /// True for any direct Devanagari layout.
    pub const fn is_direct(self) -> bool {
        matches!(self, Self::Direct(_))
    }

    /// True for English passthrough mode.
    pub const fn is_english(self) -> bool {
        matches!(self, Self::English)
    }
}

/// Text shown underlined inline in the document while typing a Romanized word.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
pub enum InlineDisplay {
    /// Show the best Nepali (or English in mixed mode) candidate underlined (default).
    #[default]
    Nepali,
    /// Show the raw Roman letters underlined while candidates appear in the list.
    Roman,
}

/// Classification of the currently focused input field reported by the OS host.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
pub enum FieldKind {
    /// Ordinary prose, chat, document, or search text field.
    #[default]
    Text,
    /// Password entry field: Akshar stays completely out.
    Password,
    /// PIN / OTP entry field: Akshar stays completely out.
    Pin,
    /// Numeric-only field: Akshar stays completely out.
    Number,
    /// Email address field: Akshar stays completely out.
    Email,
    /// URL or street/web address field: Akshar stays completely out.
    Address,
    /// Terminal / console emulator: defaults to English unless overridden or toggled.
    Terminal,
    /// Game input surface: defaults to English unless overridden or toggled.
    Game,
    /// Host could not classify the field; treated as ordinary text.
    Unknown,
}

impl FieldKind {
    /// True for protected fields where Akshar passes every key through untouched,
    /// sends no engine requests, shows no list, learns nothing, and retains nothing.
    pub const fn is_protected(self) -> bool {
        matches!(
            self,
            Self::Password | Self::Pin | Self::Number | Self::Email | Self::Address
        )
    }

    /// True for fields (terminals and games) that start in English unless overridden.
    pub const fn defaults_to_english(self) -> bool {
        matches!(self, Self::Terminal | Self::Game)
    }
}

/// Host editor capabilities for the currently focused field.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct HostCapabilities {
    /// True when the host can delete `N` UTF-16 code units before the caret.
    pub can_delete_before_caret: bool,
    /// True when the host notifies [`SessionEvent::CaretMoved`] on cursor jumps.
    pub tracks_caret_moves: bool,
}

impl Default for HostCapabilities {
    fn default() -> Self {
        Self {
            can_delete_before_caret: true,
            tracks_caret_moves: true,
        }
    }
}

/// Context passed by the host when focus enters an input field.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
pub struct FocusContext {
    pub field_kind: FieldKind,
    /// True when the host signals a private session: typing works, nothing personal is used or learned.
    pub private_session: bool,
    /// Optional per-application mode remembered by the host (e.g. for terminals/games).
    pub mode_override: Option<TypingMode>,
    pub capabilities: HostCapabilities,
}

impl FocusContext {
    /// Convenience constructor for an ordinary focused field of `field_kind`.
    pub const fn of(field_kind: FieldKind) -> Self {
        Self {
            field_kind,
            private_session: false,
            mode_override: None,
            capabilities: HostCapabilities {
                can_delete_before_caret: true,
                tracks_caret_moves: true,
            },
        }
    }

    /// Marks this focus session as private/secure.
    pub const fn with_private_session(mut self, private_session: bool) -> Self {
        self.private_session = private_session;
        self
    }

    /// Applies a per-application remembered mode override.
    pub const fn with_mode_override(mut self, mode: TypingMode) -> Self {
        self.mode_override = Some(mode);
        self
    }

    /// Sets editor capabilities for this field.
    pub const fn with_capabilities(mut self, capabilities: HostCapabilities) -> Self {
        self.capabilities = capabilities;
        self
    }
}

/// Caller-supplied time values so `akshar-session` never reads the system clock.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Default)]
pub struct SessionClock {
    /// Calendar day as days since Unix epoch (1970-01-01).
    pub epoch_day: i64,
    /// Monotonic host timestamp in milliseconds.
    pub now_ms: u64,
}

/// User-configurable desktop typing settings.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SessionSettings {
    /// Preferred typing mode outside terminals/games and protected fields.
    pub mode: TypingMode,
    /// Whether underlined Romanized preedit shows Nepali (default) or Roman letters.
    pub inline_display: InlineDisplay,
    /// Convert digits `0`..`9` to Nepali digits `०`..`९` in Romanized modes.
    pub nepali_digits: bool,
    /// Enable next-word suggestions when no word is being typed (off by default).
    pub next_word_suggestions: bool,
    /// Enable suggestion list on direct Devanagari layouts (off by default).
    pub direct_layout_suggestions: bool,
    /// Allow pre-base `ि` reordering on Traditional Bakaman (Preeti Half-Shift always enables it).
    pub bakaman_preeti_ikar_reorder: bool,
    /// Quick "do not learn" switch: when `false`, typing still works but personal data
    /// is never read or written and no `Learn`/`Unlearn` actions are emitted.
    pub learning_enabled: bool,
    /// Allow reading the user's personal dictionary / learned overlay (ignored when `!learning_enabled`).
    pub use_personal_data: bool,
    /// Allow possibly offensive dictionary entries in suggestions.
    pub allow_possibly_offensive: bool,
    /// Opt-in autocorrect flag forwarded to `akshar-core`.
    pub autocorrect_opt_in: bool,
    /// Maximum candidate rows requested from `akshar-core` (clamped `1..=16`, default `5`).
    pub max_candidates: u8,
    /// Shortcut toggling Nepali <-> English (`None` disables in-session toggle).
    pub mode_switch_shortcut: Option<Shortcut>,
    /// Maximum milliseconds the host should wait for a pending engine answer on Space/Enter/Tab
    /// before falling back to the Roman letters (`0` disables waiting and uses immediate fallback).
    pub engine_wait_timeout_ms: u32,
}

impl Default for SessionSettings {
    fn default() -> Self {
        Self {
            mode: TypingMode::RomanizedMixed,
            inline_display: InlineDisplay::Nepali,
            nepali_digits: false,
            next_word_suggestions: false,
            direct_layout_suggestions: false,
            bakaman_preeti_ikar_reorder: false,
            learning_enabled: true,
            use_personal_data: true,
            allow_possibly_offensive: false,
            autocorrect_opt_in: false,
            max_candidates: 5,
            mode_switch_shortcut: Some(Shortcut::DEFAULT_MODE_SWITCH),
            engine_wait_timeout_ms: 25,
        }
    }
}

/// One row displayed in the desktop candidate popup.
///
/// `Debug` redacts `text` and `secondary_text`.
#[derive(Clone, PartialEq, Eq)]
pub struct CandidateRow {
    pub text: String,
    pub secondary_text: Option<String>,
    pub kind: CandidateKind,
    pub is_verbatim: bool,
    pub is_removable: bool,
}

impl fmt::Debug for CandidateRow {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("CandidateRow")
            .field("text_len", &self.text.len())
            .field(
                "secondary_len",
                &self.secondary_text.as_ref().map(String::len),
            )
            .field("kind", &self.kind)
            .field("is_verbatim", &self.is_verbatim)
            .field("is_removable", &self.is_removable)
            .finish()
    }
}

/// Full state of the candidate list popup shown next to the cursor.
///
/// `Debug` redacts candidate text and Roman letters.
#[derive(Clone, PartialEq, Eq)]
pub struct CandidateList {
    pub rows: Vec<CandidateRow>,
    /// Index of the currently highlighted row (always `< rows.len()` when non-empty).
    pub highlighted: usize,
    /// Raw Roman letters typed for the current word (empty in direct or next-word lists).
    pub roman: String,
    /// True once the user has navigated into the list with Up/Down (digits `1`..`5` pick directly).
    pub entered: bool,
}

impl fmt::Debug for CandidateList {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("CandidateList")
            .field("row_count", &self.rows.len())
            .field("highlighted", &self.highlighted)
            .field("roman_len", &self.roman.len())
            .field("entered", &self.entered)
            .finish()
    }
}

/// Engine lookup emitted by [`crate::Session`] for synchronous or out-of-process execution.
///
/// Wraps [`akshar_core::SuggestionRequest`] with a privacy-safe [`fmt::Debug`].
#[derive(Clone, PartialEq, Eq)]
pub struct EngineRequest {
    pub generation: u64,
    pub request: SuggestionRequest,
}

impl fmt::Debug for EngineRequest {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("EngineRequest")
            .field("generation", &self.generation)
            .field("mode", &self.request.mode)
            .field("composing_len", &self.request.composing.len())
            .field("max_candidates", &self.request.max_candidates)
            .field("privacy", &self.request.privacy)
            .field("epoch_day", &self.request.epoch_day)
            .finish()
    }
}

/// Engine reply fed back into [`crate::Session`] once `AksharEngine::suggest` finishes.
///
/// `Debug` redacts all candidate text.
#[derive(Clone, PartialEq)]
pub struct EngineAnswer {
    pub generation: u64,
    pub result: CoreResult<SuggestionResponse>,
}

impl fmt::Debug for EngineAnswer {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        let mut s = f.debug_struct("EngineAnswer");
        s.field("generation", &self.generation);
        match &self.result {
            Ok(resp) => {
                s.field("status", &"ok")
                    .field("candidate_count", &resp.candidates.len())
                    .field("auto_commit_index", &resp.auto_commit_index);
            }
            Err(err) => {
                s.field("status", &"err").field("error", err);
            }
        }
        s.finish()
    }
}

/// Learning or unlearning feedback emitted for the host to forward to `AksharEngine::mutate_overlay`.
///
/// `Debug` redacts all words and Roman spellings.
#[derive(Clone, PartialEq, Eq)]
pub enum LearningAction {
    /// Record a committed word (and Romanized preference when `roman_input` is `Some`).
    LearnChoice {
        word: String,
        previous_word: Option<String>,
        roman_input: Option<String>,
        is_verbatim: bool,
        is_auto_committed: bool,
        epoch_day: i64,
    },
    /// Unlearn / record rejection after Backspace restores Roman letters straight after a write.
    UnlearnChoice {
        raw_typed: String,
        rejected_text: String,
        epoch_day: i64,
    },
    /// Block a candidate word from future suggestions after explicit user removal.
    BlockWord { word: String },
}

impl LearningAction {
    /// Converts this learning action into `akshar-core` [`OverlayMutation`] records.
    pub fn into_overlay_mutations(self) -> Vec<OverlayMutation> {
        match self {
            Self::LearnChoice {
                word,
                previous_word,
                roman_input,
                is_verbatim,
                is_auto_committed,
                epoch_day,
            } => {
                let mut out = Vec::with_capacity(2);
                out.push(OverlayMutation::RecordCommit {
                    word: word.clone(),
                    previous_word,
                    privacy: PrivacyMode::Normal,
                });
                if let Some(roman) = roman_input {
                    out.push(OverlayMutation::RecordRomanizedPreference {
                        roman_input: roman,
                        target_word: word,
                        is_verbatim,
                        is_auto_committed,
                        epoch_day,
                        privacy: PrivacyMode::Normal,
                    });
                }
                out
            }
            Self::UnlearnChoice {
                raw_typed,
                rejected_text,
                epoch_day,
            } => vec![OverlayMutation::RecordRejection {
                raw_typed,
                rejected_text,
                epoch_day,
                privacy: PrivacyMode::Normal,
            }],
            Self::BlockWord { word } => vec![OverlayMutation::BlockWord {
                word,
                privacy: PrivacyMode::Normal,
            }],
        }
    }
}

impl fmt::Debug for LearningAction {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::LearnChoice {
                word,
                previous_word,
                roman_input,
                is_verbatim,
                is_auto_committed,
                epoch_day,
            } => f
                .debug_struct("LearnChoice")
                .field("word_len", &word.len())
                .field("has_previous", &previous_word.is_some())
                .field("roman_len", &roman_input.as_ref().map(String::len))
                .field("is_verbatim", is_verbatim)
                .field("is_auto_committed", is_auto_committed)
                .field("epoch_day", epoch_day)
                .finish(),
            Self::UnlearnChoice {
                raw_typed,
                rejected_text,
                epoch_day,
            } => f
                .debug_struct("UnlearnChoice")
                .field("raw_len", &raw_typed.len())
                .field("rejected_len", &rejected_text.len())
                .field("epoch_day", epoch_day)
                .finish(),
            Self::BlockWord { word } => f
                .debug_struct("BlockWord")
                .field("word_len", &word.len())
                .finish(),
        }
    }
}

/// All external inputs delivered by a desktop host to [`crate::Session`].
#[derive(Clone, PartialEq)]
pub enum SessionEvent {
    /// A hardware/OS key press or release.
    Key(KeyEvent),
    /// Input focus entered a field (or switched to a different field/window).
    FocusIn(FocusContext),
    /// Host updated capabilities, privacy flag, or field kind for the already-focused field.
    UpdateContext(FocusContext),
    /// Input focus left the current field.
    FocusOut,
    /// The user moved the caret (mouse click or cursor jump).
    CaretMoved,
    /// The user clicked candidate row `index` in the visible list.
    CandidateClicked { index: usize },
    /// The user requested removal/blocking of candidate row `index`.
    CandidateRemoved { index: usize },
    /// Answer returned by `AksharEngine` for an earlier [`Action::RequestEngine`].
    EngineAnswer(EngineAnswer),
    /// Bounded wait requested by [`Action::WaitForEngine`] expired without a matching answer.
    EngineWaitTimedOut { generation: u64 },
    /// Updated user settings.
    UpdateSettings(SessionSettings),
    /// Updated calendar day / monotonic host clock values.
    SetClock(SessionClock),
}

impl fmt::Debug for SessionEvent {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Key(k) => f.debug_tuple("Key").field(k).finish(),
            Self::FocusIn(ctx) => f.debug_tuple("FocusIn").field(ctx).finish(),
            Self::UpdateContext(ctx) => f.debug_tuple("UpdateContext").field(ctx).finish(),
            Self::FocusOut => f.write_str("FocusOut"),
            Self::CaretMoved => f.write_str("CaretMoved"),
            Self::CandidateClicked { index } => f
                .debug_struct("CandidateClicked")
                .field("index", index)
                .finish(),
            Self::CandidateRemoved { index } => f
                .debug_struct("CandidateRemoved")
                .field("index", index)
                .finish(),
            Self::EngineAnswer(ans) => f.debug_tuple("EngineAnswer").field(ans).finish(),
            Self::EngineWaitTimedOut { generation } => f
                .debug_struct("EngineWaitTimedOut")
                .field("generation", generation)
                .finish(),
            Self::UpdateSettings(s) => f.debug_tuple("UpdateSettings").field(s).finish(),
            Self::SetClock(c) => f.debug_tuple("SetClock").field(c).finish(),
        }
    }
}

/// Ordered side-effect emitted by [`crate::Session`] for the host to apply.
///
/// `Debug` redacts all preedit and committed text.
#[derive(Clone, PartialEq)]
pub enum Action {
    /// Set or update the underlined composing word and caret offset in UTF-16 code units.
    SetPreedit { text: String, caret_utf16: u32 },
    /// Clear the underlined composing word without committing it.
    ClearPreedit,
    /// Write final text into the document at the caret.
    CommitText(String),
    /// Delete `N` UTF-16 code units immediately before the caret.
    DeleteBeforeCaret(u32),
    /// Show the candidate list (transitions hidden -> visible).
    ShowCandidates(CandidateList),
    /// Update an already-visible candidate list.
    UpdateCandidates(CandidateList),
    /// Hide the candidate list (transitions visible -> hidden).
    HideCandidates,
    /// Dispatch a suggestion query to `AksharEngine` (sync or async over IPC).
    RequestEngine(EngineRequest),
    /// Perform a bounded wait (up to `timeout_ms`) for `generation`, then feed back
    /// either [`SessionEvent::EngineAnswer`] or [`SessionEvent::EngineWaitTimedOut`].
    WaitForEngine { generation: u64, timeout_ms: u32 },
    /// Consume the key event so the application does not also process it.
    SwallowKey,
    /// Pass the key event on to the application untouched.
    PassThroughKey,
    /// Forward a learn/unlearn/block event to `AksharEngine::mutate_overlay`.
    Learn(LearningAction),
    /// Inform the host that the active typing mode changed.
    ModeChanged(TypingMode),
}

impl fmt::Debug for Action {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::SetPreedit { text, caret_utf16 } => f
                .debug_struct("SetPreedit")
                .field("text_len", &text.len())
                .field("caret_utf16", caret_utf16)
                .finish(),
            Self::ClearPreedit => f.write_str("ClearPreedit"),
            Self::CommitText(text) => f
                .debug_struct("CommitText")
                .field("text_len", &text.len())
                .finish(),
            Self::DeleteBeforeCaret(n) => f.debug_tuple("DeleteBeforeCaret").field(n).finish(),
            Self::ShowCandidates(list) => f.debug_tuple("ShowCandidates").field(list).finish(),
            Self::UpdateCandidates(list) => f.debug_tuple("UpdateCandidates").field(list).finish(),
            Self::HideCandidates => f.write_str("HideCandidates"),
            Self::RequestEngine(req) => f.debug_tuple("RequestEngine").field(req).finish(),
            Self::WaitForEngine {
                generation,
                timeout_ms,
            } => f
                .debug_struct("WaitForEngine")
                .field("generation", generation)
                .field("timeout_ms", timeout_ms)
                .finish(),
            Self::SwallowKey => f.write_str("SwallowKey"),
            Self::PassThroughKey => f.write_str("PassThroughKey"),
            Self::Learn(l) => f.debug_tuple("Learn").field(l).finish(),
            Self::ModeChanged(m) => f.debug_tuple("ModeChanged").field(m).finish(),
        }
    }
}
