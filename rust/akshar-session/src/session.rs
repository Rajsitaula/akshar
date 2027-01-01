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

//! Pure desktop typing state machine shared by Windows TSF, macOS IMK, and Linux IBus/Fcitx5.

use std::fmt;
use std::sync::Arc;

use akshar_core::traits::UnicodeProcessor;
use akshar_core::{
    CandidateKind, FieldPolicy, InputMode, PrivacyMode, SuggestionRequest, SuggestionResponse,
    TransliterationMode,
};

use crate::direct::{
    ascii_digit_to_devanagari, map_physical_direct_key, DirectLayout, PREETI_HOOK_STR,
};
use crate::keys::{KeyEvent, KeyPhase, PhysicalKey};
use crate::types::{
    Action, CandidateList, CandidateRow, EngineAnswer, EngineRequest, FieldKind, FocusContext,
    HostCapabilities, InlineDisplay, LearningAction, SessionClock, SessionEvent, SessionSettings,
    TypingMode,
};

/// Upper bound on a single Romanized composing token so held keys cannot exhaust memory.
pub const MAX_COMPOSING_CHARS: usize = 128;

/// Maximum UTF-8 bytes of `text_before_cursor` forwarded to `akshar-core`.
const MAX_BEFORE_CONTEXT_BYTES: usize = 256;

/// Maximum UTF-8 bytes of `text_after_cursor` forwarded to `akshar-core`.
const MAX_AFTER_CONTEXT_BYTES: usize = 16;

/// Maximum UTF-16 code units kept for stateless direct Devanagari syllable composition.
const MAX_DIRECT_PRECEDING_UTF16: usize = 32;

/// Maximum simultaneous swallowed keys tracked for balanced key-up delivery.
const MAX_SWALLOWED_KEYS: usize = 16;

#[derive(Clone, Copy, PartialEq, Eq)]
enum RequestKind {
    Romanized,
    Direct,
    NextWord,
}

#[derive(Clone, Copy, PartialEq, Eq)]
struct PendingRequest {
    generation: u64,
    kind: RequestKind,
}

#[derive(Clone, PartialEq, Eq)]
enum WaitTrigger {
    Space {
        physical: PhysicalKey,
    },
    Enter {
        physical: PhysicalKey,
    },
    Tab {
        physical: PhysicalKey,
    },
    Navigate {
        physical: PhysicalKey,
        delta: i8,
    },
    Digit {
        physical: PhysicalKey,
        digit: char,
    },
    Punctuation {
        physical: PhysicalKey,
        ends_sentence: bool,
    },
}

#[derive(Clone, PartialEq, Eq)]
struct PendingWait {
    generation: u64,
    trigger: WaitTrigger,
}

#[derive(Clone, PartialEq, Eq)]
struct RestoreState {
    roman: String,
    written: String,
    written_utf16: u32,
    committed_word: String,
    previous_word_before_commit: Option<String>,
    previous_previous_before_commit: Option<String>,
    can_unlearn: bool,
}

/// Platform-independent desktop typing state machine.
///
/// Holds no threads, clocks, OS handles, or global state. Every input event returns
/// an ordered `Vec<Action>` immediately; asynchronous engine lookups are correlated
/// by monotonic generation numbers and bounded waits.
pub struct Session {
    settings: SessionSettings,
    unicode: Option<Arc<dyn UnicodeProcessor>>,
    clock: SessionClock,

    focused: bool,
    field_kind: FieldKind,
    private_session: bool,
    capabilities: HostCapabilities,
    active_mode: TypingMode,
    last_nepali_mode: TypingMode,
    next_generation: u64,

    // Ephemeral per-focus typing buffers (wiped completely on FocusOut or silent focus).
    composing: String,
    shown_preedit: String,
    candidates: Vec<CandidateRow>,
    smart_phrase_replace_utf16: u32,
    auto_commit_index: Option<usize>,
    highlighted: usize,
    list_entered: bool,
    candidates_visible: bool,
    candidates_from_engine: bool,
    restored_showing_roman: bool,
    restored_word_once: bool,
    pending_request: Option<PendingRequest>,
    pending_wait: Option<PendingWait>,
    restore: Option<RestoreState>,
    previous_word: Option<String>,
    previous_previous_word: Option<String>,
    direct_preceding: String,
    direct_word: String,
    swallowed_keys: Vec<PhysicalKey>,
}

impl fmt::Debug for Session {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("Session")
            .field("focused", &self.focused)
            .field("field_kind", &self.field_kind)
            .field("private_session", &self.private_session)
            .field("active_mode", &self.active_mode)
            .field("last_nepali_mode", &self.last_nepali_mode)
            .field("composing_len", &self.composing.len())
            .field("preedit_len", &self.shown_preedit.len())
            .field("candidate_count", &self.candidates.len())
            .field("candidates_visible", &self.candidates_visible)
            .field("list_entered", &self.list_entered)
            .field("has_pending_request", &self.pending_request.is_some())
            .field("has_pending_wait", &self.pending_wait.is_some())
            .field("has_restore_state", &self.restore.is_some())
            .field("swallowed_key_count", &self.swallowed_keys.len())
            .finish()
    }
}

impl Session {
    /// Creates a new typing session with `settings` and no [`UnicodeProcessor`].
    ///
    /// Direct Devanagari layouts still map keys cleanly without a processor (inserting
    /// mapped characters verbatim and swallowing the Preeti hook sentinel); attach a
    /// [`UnicodeProcessor`] via [`Self::with_unicode_processor`] for full Devanagari
    /// syllable composition and Preeti Half-Shift real-time rules.
    pub fn new(settings: SessionSettings) -> Self {
        let active_mode = settings.mode;
        let last_nepali_mode = if active_mode.is_english() {
            TypingMode::RomanizedMixed
        } else {
            active_mode
        };
        Self {
            settings,
            unicode: None,
            clock: SessionClock::default(),
            focused: true,
            field_kind: FieldKind::Text,
            private_session: false,
            capabilities: HostCapabilities::default(),
            active_mode,
            last_nepali_mode,
            next_generation: 1,
            composing: String::new(),
            shown_preedit: String::new(),
            candidates: Vec::new(),
            smart_phrase_replace_utf16: 0,
            auto_commit_index: None,
            highlighted: 0,
            list_entered: false,
            candidates_visible: false,
            candidates_from_engine: false,
            restored_showing_roman: false,
            restored_word_once: false,
            pending_request: None,
            pending_wait: None,
            restore: None,
            previous_word: None,
            previous_previous_word: None,
            direct_preceding: String::new(),
            direct_word: String::new(),
            swallowed_keys: Vec::new(),
        }
    }

    /// Creates a new typing session wired to an `akshar-core` [`UnicodeProcessor`].
    pub fn with_unicode_processor(
        settings: SessionSettings,
        unicode: Arc<dyn UnicodeProcessor>,
    ) -> Self {
        let mut session = Self::new(settings);
        session.unicode = Some(unicode);
        session
    }

    /// Replaces or attaches the [`UnicodeProcessor`] used for direct layouts.
    pub fn set_unicode_processor(&mut self, unicode: Option<Arc<dyn UnicodeProcessor>>) {
        self.unicode = unicode;
    }

    /// Returns the currently effective typing mode for the focused field.
    pub const fn active_mode(&self) -> TypingMode {
        self.active_mode
    }

    /// Returns the active settings.
    pub const fn settings(&self) -> &SessionSettings {
        &self.settings
    }

    /// Returns the currently focused field kind.
    pub const fn field_kind(&self) -> FieldKind {
        self.field_kind
    }

    /// Returns `true` when currently focused on a protected field, where Akshar stays out completely.
    ///
    /// A private session in an ordinary field is not silent: typing and the list work as on Android,
    /// without personal data and without learning.
    pub const fn is_silent(&self) -> bool {
        self.field_kind.is_protected()
    }

    /// Returns `true` when a Romanized composing word is currently open.
    pub fn is_composing(&self) -> bool {
        !self.composing.is_empty()
    }

    /// Returns `true` when all ephemeral text and history buffers are empty.
    ///
    /// Always holds after [`SessionEvent::FocusOut`] and throughout protected focus.
    pub fn buffers_are_empty(&self) -> bool {
        self.composing.is_empty()
            && self.shown_preedit.is_empty()
            && self.candidates.is_empty()
            && !self.candidates_visible
            && self.pending_request.is_none()
            && self.pending_wait.is_none()
            && self.restore.is_none()
            && self.previous_word.is_none()
            && self.previous_previous_word.is_none()
            && self.direct_preceding.is_empty()
            && self.direct_word.is_empty()
            && self.swallowed_keys.is_empty()
    }

    /// Processes any [`SessionEvent`] and returns the ordered actions to apply.
    pub fn handle(&mut self, event: SessionEvent) -> Vec<Action> {
        match event {
            SessionEvent::Key(key) => self.handle_key(key),
            SessionEvent::FocusIn(ctx) => self.focus_in(ctx),
            SessionEvent::UpdateContext(ctx) => self.update_context(ctx),
            SessionEvent::FocusOut => self.focus_out(),
            SessionEvent::CaretMoved => self.caret_moved(),
            SessionEvent::CandidateClicked { index } => self.candidate_clicked(index),
            SessionEvent::CandidateRemoved { index } => self.candidate_removed(index),
            SessionEvent::EngineAnswer(answer) => self.handle_engine_answer(answer),
            SessionEvent::EngineWaitTimedOut { generation } => self.handle_wait_timeout(generation),
            SessionEvent::UpdateSettings(settings) => self.update_settings(settings),
            SessionEvent::SetClock(clock) => {
                self.clock = clock;
                Vec::new()
            }
        }
    }

    /// Convenience wrapper for [`SessionEvent::Key`].
    pub fn handle_key(&mut self, key: KeyEvent) -> Vec<Action> {
        let mut actions = Vec::new();

        // Key releases only balance previously swallowed presses and never mutate text.
        if key.phase == KeyPhase::Release {
            if self.pending_wait.is_some() {
                self.flush_abandoned_wait(&mut actions);
            }
            if self.take_swallowed_key(key.physical) {
                actions.push(Action::SwallowKey);
            } else {
                actions.push(Action::PassThroughKey);
            }
            return actions;
        }

        // Protected fields: stay out completely.
        if self.is_silent() {
            actions.push(Action::PassThroughKey);
            return actions;
        }

        // If the host sent another key without first delivering EngineAnswer or
        // EngineWaitTimedOut for an earlier WaitForEngine, resolve the earlier wait
        // safely with its Roman fallback so no typed text is lost.
        if self.pending_wait.is_some() {
            self.flush_abandoned_wait(&mut actions);
        }

        // Bare modifier presses never interrupt composing or direct sequences.
        if key.physical.is_modifier() {
            actions.push(Action::PassThroughKey);
            return actions;
        }

        // Mode-switch shortcut works in all non-silent modes (including English and Direct).
        if let Some(shortcut) = self.settings.mode_switch_shortcut {
            if shortcut.matches(key.physical, key.modifiers) {
                if !key.repeat {
                    self.toggle_nepali_english(&mut actions);
                }
                self.record_swallowed_key(key.physical);
                actions.push(Action::SwallowKey);
                return actions;
            }
        }

        match self.active_mode {
            TypingMode::English => {
                actions.push(Action::PassThroughKey);
            }
            TypingMode::RomanizedMixed | TypingMode::RomanizedNepaliOnly => {
                self.handle_romanized_key(&key, &mut actions);
            }
            TypingMode::Direct(layout) => {
                self.handle_direct_key(layout, &key, &mut actions);
            }
        }

        actions
    }

    /// Convenience wrapper for [`SessionEvent::FocusIn`].
    pub fn focus_in(&mut self, ctx: FocusContext) -> Vec<Action> {
        let mut actions = Vec::new();
        // Focus is now in a potentially different field. Never write an earlier field's
        // uncommitted text into this new field; only clear UI state and wipe buffers.
        if !self.shown_preedit.is_empty() {
            self.shown_preedit.clear();
            actions.push(Action::ClearPreedit);
        }
        if self.candidates_visible {
            self.candidates_visible = false;
            actions.push(Action::HideCandidates);
        }
        self.wipe_all_buffers();

        self.focused = true;
        self.field_kind = ctx.field_kind;
        self.private_session = ctx.private_session;
        self.capabilities = ctx.capabilities;

        let previous_mode = self.active_mode;
        if self.is_silent() {
            // Keep active_mode untouched visually; all input passes through silently.
            return actions;
        }

        let target_mode = if let Some(override_mode) = ctx.mode_override {
            override_mode
        } else if ctx.field_kind.defaults_to_english() {
            TypingMode::English
        } else {
            self.settings.mode
        };
        if !target_mode.is_english() {
            self.last_nepali_mode = target_mode;
        }
        self.active_mode = target_mode;
        if self.active_mode != previous_mode {
            actions.push(Action::ModeChanged(self.active_mode));
        }
        actions
    }

    /// Convenience wrapper for [`SessionEvent::UpdateContext`].
    ///
    /// Applies post-focus host updates (capabilities, privacy flag, or content type)
    /// without wiping in-progress composing text when remaining in an active field.
    /// Entering a protected field clears UI without committing and wipes all buffers.
    pub fn update_context(&mut self, ctx: FocusContext) -> Vec<Action> {
        let mut actions = Vec::new();
        let was_silent = self.is_silent();
        let old_field_kind = self.field_kind;
        let old_mode = self.active_mode;

        self.field_kind = ctx.field_kind;
        self.private_session = ctx.private_session;
        self.capabilities = ctx.capabilities;

        if self.is_silent() {
            if !self.shown_preedit.is_empty() {
                self.shown_preedit.clear();
                actions.push(Action::ClearPreedit);
            }
            if self.candidates_visible {
                self.candidates_visible = false;
                actions.push(Action::HideCandidates);
            }
            self.wipe_all_buffers();
            return actions;
        }

        if !self.capabilities.can_delete_before_caret || !self.capabilities.tracks_caret_moves {
            self.restore = None;
        } else if !self.learning_allowed() {
            if let Some(ref mut restore) = self.restore {
                restore.can_unlearn = false;
            }
        }

        let mode_context_changed = was_silent
            || ctx.field_kind.defaults_to_english() != old_field_kind.defaults_to_english()
            || ctx.mode_override.is_some();
        if mode_context_changed {
            let target_mode = if let Some(override_mode) = ctx.mode_override {
                override_mode
            } else if ctx.field_kind.defaults_to_english() {
                TypingMode::English
            } else {
                self.settings.mode
            };
            if !target_mode.is_english() {
                self.last_nepali_mode = target_mode;
            }
            if target_mode != old_mode {
                if self.pending_wait.is_some() {
                    self.flush_abandoned_wait(&mut actions);
                }
                if !self.composing.is_empty() {
                    self.commit_shown_preedit(&mut actions);
                } else if self.candidates_visible {
                    self.hide_candidates(&mut actions);
                }
                self.clear_direct_context();
                self.restore = None;
                self.active_mode = target_mode;
                actions.push(Action::ModeChanged(self.active_mode));
            }
        }
        actions
    }

    /// Convenience wrapper for [`SessionEvent::FocusOut`].
    pub fn focus_out(&mut self) -> Vec<Action> {
        let mut actions = Vec::new();
        if !self.is_silent() {
            if self.pending_wait.is_some() {
                self.flush_abandoned_wait(&mut actions);
            }
            if !self.composing.is_empty() {
                self.commit_shown_preedit(&mut actions);
            } else if self.candidates_visible {
                self.hide_candidates(&mut actions);
            }
        }
        self.wipe_all_buffers();
        self.focused = false;
        actions
    }

    /// Convenience wrapper for [`SessionEvent::CaretMoved`].
    pub fn caret_moved(&mut self) -> Vec<Action> {
        let mut actions = Vec::new();
        if self.is_silent() {
            return actions;
        }
        if self.pending_wait.is_some() {
            self.flush_abandoned_wait(&mut actions);
        }
        if !self.composing.is_empty() {
            self.commit_shown_preedit(&mut actions);
        } else if self.candidates_visible {
            self.hide_candidates(&mut actions);
        }
        self.invalidate_after_cursor_jump();
        actions
    }

    /// Convenience wrapper for [`SessionEvent::CandidateClicked`].
    pub fn candidate_clicked(&mut self, index: usize) -> Vec<Action> {
        let mut actions = Vec::new();
        if self.is_silent() {
            return actions;
        }
        if self.pending_wait.is_some() {
            self.flush_abandoned_wait(&mut actions);
        }
        // Ignore clicks while a newer lookup is in flight so stale rows from an
        // earlier prefix cannot overwrite newly typed letters.
        if self.pending_request.is_some() {
            return actions;
        }
        let Some(row) = self.candidates.get(index).cloned() else {
            return actions;
        };

        if !self.composing.is_empty() {
            self.commit_romanized_candidate(row, false, false, true, &mut actions);
        } else if self.active_mode.is_direct() {
            self.commit_direct_candidate(row, false, &mut actions);
        } else {
            // Next-word candidate clicked while idle.
            self.hide_candidates(&mut actions);
            self.pending_request = None;
            actions.push(Action::CommitText(row.text.clone()));
            if row.kind == CandidateKind::Word {
                self.record_word_context(row.text);
            }
        }
        actions
    }

    /// Convenience wrapper for [`SessionEvent::CandidateRemoved`].
    pub fn candidate_removed(&mut self, index: usize) -> Vec<Action> {
        let mut actions = Vec::new();
        if self.is_silent() || self.pending_request.is_some() {
            return actions;
        }
        let Some(row) = self.candidates.get(index) else {
            return actions;
        };
        if !row.is_removable {
            return actions;
        }
        let word = row.text.clone();
        if self.learning_allowed() {
            actions.push(Action::Learn(LearningAction::BlockWord { word }));
        }
        self.candidates.remove(index);
        if self.candidates.is_empty() {
            self.hide_candidates(&mut actions);
        } else {
            if self.highlighted >= self.candidates.len() {
                self.highlighted = self.candidates.len() - 1;
            }
            self.sync_candidates(&mut actions);
        }
        if !self.composing.is_empty() {
            self.sync_preedit(&mut actions);
        }
        actions
    }

    /// Convenience wrapper for [`SessionEvent::EngineAnswer`].
    pub fn handle_engine_answer(&mut self, answer: EngineAnswer) -> Vec<Action> {
        let mut actions = Vec::new();
        if self.is_silent() {
            return actions;
        }
        let Some(pending) = self.pending_request else {
            return actions;
        };
        if pending.generation != answer.generation {
            // Stale answer from an older keystroke or earlier word: ignore completely.
            return actions;
        }
        self.pending_request = None;

        let wait = match self.pending_wait.take() {
            Some(w) if w.generation == answer.generation => Some(w),
            other => {
                self.pending_wait = other;
                None
            }
        };

        match (pending.kind, answer.result) {
            (RequestKind::Romanized, Ok(resp)) => {
                if self.composing.is_empty() {
                    return actions;
                }
                self.apply_engine_response(resp);
                if let Some(wait) = wait {
                    self.complete_wait(wait.trigger, false, &mut actions);
                } else {
                    self.sync_preedit(&mut actions);
                    self.sync_candidates(&mut actions);
                }
            }
            (RequestKind::Romanized, Err(_)) => {
                // Engine returned Unsupported, Cancelled, or another error: degrade to Roman letters.
                self.clear_candidates_only();
                self.candidates_from_engine = false;
                if let Some(wait) = wait {
                    self.complete_wait(wait.trigger, true, &mut actions);
                } else {
                    self.sync_preedit(&mut actions);
                    self.sync_candidates(&mut actions);
                }
            }
            (RequestKind::Direct, Ok(resp)) => {
                if self.direct_word.is_empty() {
                    return actions;
                }
                self.apply_engine_response(resp);
                self.sync_candidates(&mut actions);
            }
            (RequestKind::NextWord, Ok(resp)) => {
                if !self.composing.is_empty() {
                    return actions;
                }
                self.apply_engine_response(resp);
                self.sync_candidates(&mut actions);
            }
            (RequestKind::Direct | RequestKind::NextWord, Err(_)) => {
                self.hide_candidates(&mut actions);
            }
        }

        actions
    }

    /// Convenience wrapper for [`SessionEvent::EngineWaitTimedOut`].
    pub fn handle_wait_timeout(&mut self, generation: u64) -> Vec<Action> {
        let mut actions = Vec::new();
        if self.is_silent() {
            return actions;
        }
        let Some(wait) = self.pending_wait.take() else {
            return actions;
        };
        if wait.generation != generation {
            self.pending_wait = Some(wait);
            return actions;
        }
        if self
            .pending_request
            .is_some_and(|p| p.generation == generation)
        {
            self.pending_request = None;
        }
        self.clear_candidates_only();
        self.candidates_from_engine = false;
        self.complete_wait(wait.trigger, true, &mut actions);
        actions
    }

    /// Convenience wrapper for [`SessionEvent::UpdateSettings`].
    pub fn update_settings(&mut self, new_settings: SessionSettings) -> Vec<Action> {
        let mut actions = Vec::new();
        let old_mode = self.active_mode;
        let mode_setting_changed = new_settings.mode != self.active_mode;
        let inline_changed = new_settings.inline_display != self.settings.inline_display;

        self.settings = new_settings;
        if !self.settings.mode.is_english() {
            self.last_nepali_mode = self.settings.mode;
        }
        if !self.learning_allowed() {
            if let Some(ref mut restore) = self.restore {
                restore.can_unlearn = false;
            }
        }

        if self.is_silent() {
            return actions;
        }

        if mode_setting_changed {
            if self.pending_wait.is_some() {
                self.flush_abandoned_wait(&mut actions);
            }
            if !self.composing.is_empty() {
                self.commit_shown_preedit(&mut actions);
            } else if self.candidates_visible {
                self.hide_candidates(&mut actions);
            }
            self.clear_direct_context();
            self.restore = None;
            self.active_mode = self.settings.mode;
            if self.active_mode != old_mode {
                actions.push(Action::ModeChanged(self.active_mode));
            }
        } else if inline_changed && !self.composing.is_empty() {
            self.sync_preedit(&mut actions);
        }

        if !self.settings.direct_layout_suggestions
            && self.active_mode.is_direct()
            && self.candidates_visible
        {
            self.hide_candidates(&mut actions);
            self.pending_request = None;
        }

        actions
    }

    // -------------------------------------------------------------------------
    // Romanized Nepali typing rules (DESKTOP-DESIGN.md key table)
    // -------------------------------------------------------------------------

    fn handle_romanized_key(&mut self, key: &KeyEvent, actions: &mut Vec<Action>) {
        let composing = !self.composing.is_empty();

        // 1. Ctrl / Alt / Cmd / Win shortcut combinations (AltGr is NOT a shortcut).
        if key.modifiers.has_shortcut() {
            self.restore = None;
            if composing {
                self.commit_shown_preedit(actions);
                self.clear_sentence_context();
            } else if self.candidates_visible {
                self.hide_candidates(actions);
            }
            actions.push(Action::PassThroughKey);
            return;
        }

        // 2. Dead keys: commit what is shown and let the OS dead-key state machine handle it.
        if key.is_dead_key {
            self.restore = None;
            if composing {
                self.commit_shown_preedit(actions);
            } else if self.candidates_visible {
                self.hide_candidates(actions);
            }
            actions.push(Action::PassThroughKey);
            return;
        }

        // 3. Space.
        if key.physical == PhysicalKey::Space {
            self.restore = None;
            if composing {
                if let Some(gen) = self.pending_romanized_generation() {
                    self.start_wait_or_fallback(
                        gen,
                        WaitTrigger::Space {
                            physical: key.physical,
                        },
                        actions,
                    );
                } else {
                    self.finish_romanized_space(key.physical, false, actions);
                }
            } else {
                if self.candidates_visible {
                    if self.list_entered {
                        if let Some(row) = self.candidates.get(self.highlighted).cloned() {
                            self.hide_candidates(actions);
                            self.pending_request = None;
                            let mut text = row.text.clone();
                            text.push(' ');
                            actions.push(Action::CommitText(text));
                            if row.kind == CandidateKind::Word {
                                self.record_word_context(row.text);
                            }
                            self.record_swallowed_key(key.physical);
                            actions.push(Action::SwallowKey);
                            return;
                        }
                    }
                    self.hide_candidates(actions);
                }
                actions.push(Action::PassThroughKey);
            }
            return;
        }

        // 4. Enter (main or numpad).
        if key.physical.is_enter() {
            self.restore = None;
            if composing {
                if let Some(gen) = self.pending_romanized_generation() {
                    self.start_wait_or_fallback(
                        gen,
                        WaitTrigger::Enter {
                            physical: key.physical,
                        },
                        actions,
                    );
                } else {
                    self.finish_romanized_passthrough_commit(false, true, actions);
                }
            } else {
                if self.candidates_visible {
                    if self.list_entered {
                        if let Some(row) = self.candidates.get(self.highlighted).cloned() {
                            self.hide_candidates(actions);
                            actions.push(Action::CommitText(row.text));
                            self.clear_sentence_context();
                            actions.push(Action::PassThroughKey);
                            return;
                        }
                    }
                    self.hide_candidates(actions);
                }
                self.clear_sentence_context();
                actions.push(Action::PassThroughKey);
            }
            return;
        }

        // 5. Tab.
        if key.physical == PhysicalKey::Tab {
            self.restore = None;
            if composing {
                if let Some(gen) = self.pending_romanized_generation() {
                    self.start_wait_or_fallback(
                        gen,
                        WaitTrigger::Tab {
                            physical: key.physical,
                        },
                        actions,
                    );
                } else {
                    self.finish_romanized_passthrough_commit(false, false, actions);
                }
            } else {
                if self.candidates_visible {
                    if self.list_entered {
                        if let Some(row) = self.candidates.get(self.highlighted).cloned() {
                            self.hide_candidates(actions);
                            self.pending_request = None;
                            let mut text = row.text.clone();
                            text.push(' ');
                            actions.push(Action::CommitText(text));
                            if row.kind == CandidateKind::Word {
                                self.record_word_context(row.text);
                            }
                            self.record_swallowed_key(key.physical);
                            actions.push(Action::SwallowKey);
                            return;
                        }
                    }
                    self.hide_candidates(actions);
                }
                actions.push(Action::PassThroughKey);
            }
            return;
        }

        // 6. Escape.
        if key.physical == PhysicalKey::Escape {
            self.restore = None;
            if composing {
                self.commit_romanized_verbatim_escape(actions);
                self.record_swallowed_key(key.physical);
                actions.push(Action::SwallowKey);
            } else if self.candidates_visible {
                self.hide_candidates(actions);
                self.record_swallowed_key(key.physical);
                actions.push(Action::SwallowKey);
            } else {
                actions.push(Action::PassThroughKey);
            }
            return;
        }

        // 7. Backspace.
        if key.physical == PhysicalKey::Backspace {
            if composing {
                self.handle_romanized_backspace_composing(key, actions);
            } else {
                self.handle_romanized_backspace_idle(key, actions);
            }
            return;
        }

        // 8. Down / Up arrows.
        if matches!(key.physical, PhysicalKey::ArrowDown | PhysicalKey::ArrowUp) {
            self.restore = None;
            let delta = if key.physical == PhysicalKey::ArrowDown {
                1
            } else {
                -1
            };
            if composing {
                if let Some(gen) = self.pending_romanized_generation() {
                    self.start_wait_or_fallback(
                        gen,
                        WaitTrigger::Navigate {
                            physical: key.physical,
                            delta,
                        },
                        actions,
                    );
                } else {
                    self.apply_list_navigation(delta, actions);
                    self.record_swallowed_key(key.physical);
                    actions.push(Action::SwallowKey);
                }
            } else if self.candidates_visible && !self.candidates.is_empty() {
                self.apply_list_navigation(delta, actions);
                self.record_swallowed_key(key.physical);
                actions.push(Action::SwallowKey);
            } else {
                actions.push(Action::PassThroughKey);
            }
            return;
        }

        // 9. Navigation keys: Left, Right, Home, End, PageUp, PageDown, Delete, Insert.
        if matches!(
            key.physical,
            PhysicalKey::ArrowLeft
                | PhysicalKey::ArrowRight
                | PhysicalKey::Home
                | PhysicalKey::End
                | PhysicalKey::PageUp
                | PhysicalKey::PageDown
                | PhysicalKey::Delete
                | PhysicalKey::Insert
                | PhysicalKey::Function(_)
        ) {
            self.restore = None;
            if composing {
                self.commit_shown_preedit(actions);
            } else if self.candidates_visible {
                self.hide_candidates(actions);
            }
            self.clear_sentence_context();
            actions.push(Action::PassThroughKey);
            return;
        }

        // 10. AltGr characters (e.g. `@`, `€`, `{`, `}`, `é`): not a shortcut, never Romanized letter.
        if key.modifiers.alt_gr {
            self.restore = None;
            if composing {
                self.commit_shown_preedit(actions);
            } else if self.candidates_visible {
                self.hide_candidates(actions);
            }
            actions.push(Action::PassThroughKey);
            return;
        }

        // 11. Inspect layout-produced character (or numpad digit with Num Lock).
        let text_char = single_char(key.text.as_deref())
            .or_else(|| key.physical.numpad_digit(key.modifiers.num_lock));

        if let Some(ch) = text_char {
            // 11a. ASCII letters start or extend the Romanized word.
            if ch.is_ascii_alphabetic() {
                self.restore = None;
                if self.composing.chars().count() >= MAX_COMPOSING_CHARS {
                    // Safety cap: flush what is shown and pass overflow key through so no letter is lost.
                    self.commit_shown_preedit(actions);
                    actions.push(Action::PassThroughKey);
                    return;
                }
                if !composing && self.candidates_visible {
                    self.hide_candidates(actions);
                }
                self.composing.push(ch);
                self.list_entered = false;
                self.highlighted = 0;
                self.restored_showing_roman = false;
                self.restored_word_once = false;
                self.candidates_from_engine = false;
                let gen = self.issue_romanized_request(key, actions);
                self.pending_request = Some(PendingRequest {
                    generation: gen,
                    kind: RequestKind::Romanized,
                });
                self.sync_preedit(actions);
                self.record_swallowed_key(key.physical);
                actions.push(Action::SwallowKey);
                return;
            }

            // 11b. Digits '0'..='9'.
            if ch.is_ascii_digit() {
                self.restore = None;
                if composing {
                    // If the user has entered the list with Up/Down, 1..=5 pick directly!
                    if self.list_entered && ('1'..='5').contains(&ch) {
                        let idx = usize::from((ch as u8) - b'1');
                        if let Some(row) = self.candidates.get(idx).cloned() {
                            self.commit_romanized_candidate(row, false, false, true, actions);
                            self.record_swallowed_key(key.physical);
                            actions.push(Action::SwallowKey);
                            return;
                        }
                    }
                    // Otherwise end the word and type the digit.
                    if let Some(gen) = self.pending_romanized_generation() {
                        self.start_wait_or_fallback(
                            gen,
                            WaitTrigger::Digit {
                                physical: key.physical,
                                digit: ch,
                            },
                            actions,
                        );
                    } else {
                        self.finish_romanized_digit(key.physical, ch, false, actions);
                    }
                    return;
                }

                // Idle with next-word list entered: 1..=5 pick directly.
                if self.candidates_visible && self.list_entered && ('1'..='5').contains(&ch) {
                    let idx = usize::from((ch as u8) - b'1');
                    if let Some(row) = self.candidates.get(idx).cloned() {
                        self.hide_candidates(actions);
                        self.pending_request = None;
                        actions.push(Action::CommitText(row.text.clone()));
                        if row.kind == CandidateKind::Word {
                            self.record_word_context(row.text);
                        }
                        self.record_swallowed_key(key.physical);
                        actions.push(Action::SwallowKey);
                        return;
                    }
                }

                if self.candidates_visible {
                    self.hide_candidates(actions);
                }
                self.emit_digit_action(key.physical, ch, actions);
                return;
            }

            // 11c. Other printable characters (punctuation, symbols, non-ASCII letters).
            self.restore = None;
            let ends_sentence = is_sentence_ending_char(ch);
            if composing {
                if let Some(gen) = self.pending_romanized_generation() {
                    self.start_wait_or_fallback(
                        gen,
                        WaitTrigger::Punctuation {
                            physical: key.physical,
                            ends_sentence,
                        },
                        actions,
                    );
                } else {
                    self.finish_romanized_passthrough_commit(false, ends_sentence, actions);
                }
                return;
            }
            if self.candidates_visible {
                self.hide_candidates(actions);
            }
            if ends_sentence {
                self.clear_sentence_context();
            }
            actions.push(Action::PassThroughKey);
            return;
        }

        // 12. Multi-character layout text or non-character key.
        self.restore = None;
        if composing {
            self.commit_shown_preedit(actions);
        } else if self.candidates_visible {
            self.hide_candidates(actions);
        }
        actions.push(Action::PassThroughKey);
    }

    fn handle_romanized_backspace_composing(&mut self, key: &KeyEvent, actions: &mut Vec<Action>) {
        self.composing.pop();
        self.list_entered = false;
        self.highlighted = 0;
        self.restored_showing_roman = false;
        self.restored_word_once = false;
        self.candidates_from_engine = false;

        if self.composing.is_empty() {
            self.pending_request = None;
            self.bump_generation();
            if !self.shown_preedit.is_empty() {
                self.shown_preedit.clear();
                actions.push(Action::ClearPreedit);
            }
            self.hide_candidates(actions);
        } else {
            let gen = self.issue_romanized_request(key, actions);
            self.pending_request = Some(PendingRequest {
                generation: gen,
                kind: RequestKind::Romanized,
            });
            self.sync_preedit(actions);
        }
        self.record_swallowed_key(key.physical);
        actions.push(Action::SwallowKey);
    }

    fn handle_romanized_backspace_idle(&mut self, key: &KeyEvent, actions: &mut Vec<Action>) {
        if self.candidates_visible {
            self.hide_candidates(actions);
        }
        // Cancel any in-flight next-word lookup before backspacing.
        if self.pending_request.is_some() {
            self.pending_request = None;
            self.bump_generation();
        }
        // Only restore on a fresh (non-repeat) Backspace right after a committed word.
        if key.repeat {
            self.restore = None;
            actions.push(Action::PassThroughKey);
            return;
        }
        let Some(restore) = self.restore.take() else {
            actions.push(Action::PassThroughKey);
            return;
        };
        if !self.capabilities.can_delete_before_caret || !self.capabilities.tracks_caret_moves {
            actions.push(Action::PassThroughKey);
            return;
        }
        if let Some(before) = key.text_before_caret.as_deref() {
            if !before.ends_with(&restore.written) {
                actions.push(Action::PassThroughKey);
                return;
            }
        }

        actions.push(Action::DeleteBeforeCaret(restore.written_utf16));
        if restore.can_unlearn && self.learning_allowed() {
            actions.push(Action::Learn(LearningAction::UnlearnChoice {
                raw_typed: restore.roman.clone(),
                rejected_text: restore.committed_word,
                epoch_day: self.clock.epoch_day,
            }));
        }

        self.previous_word = restore.previous_word_before_commit;
        self.previous_previous_word = restore.previous_previous_before_commit;
        self.composing = restore.roman;
        self.list_entered = false;
        self.highlighted = 0;
        self.restored_showing_roman = true;
        self.restored_word_once = true;
        self.candidates_from_engine = false;

        let gen = self.issue_romanized_request(key, actions);
        self.pending_request = Some(PendingRequest {
            generation: gen,
            kind: RequestKind::Romanized,
        });
        self.sync_preedit(actions);
        self.record_swallowed_key(key.physical);
        actions.push(Action::SwallowKey);
    }

    // -------------------------------------------------------------------------
    // Direct Devanagari layouts (Bakaman, Preeti Half-Shift, Phonetic, Alphabet)
    // -------------------------------------------------------------------------

    fn handle_direct_key(
        &mut self,
        layout: DirectLayout,
        key: &KeyEvent,
        actions: &mut Vec<Action>,
    ) {
        // Shortcut combinations and AltGr pass straight through.
        if key.modifiers.has_shortcut() || key.modifiers.alt_gr {
            self.clear_direct_context();
            if self.candidates_visible {
                self.hide_candidates(actions);
            }
            actions.push(Action::PassThroughKey);
            return;
        }

        // Candidate list navigation when direct suggestions are enabled and visible.
        if self.candidates_visible && !self.candidates.is_empty() {
            match key.physical {
                PhysicalKey::ArrowDown | PhysicalKey::ArrowUp => {
                    let delta = if key.physical == PhysicalKey::ArrowDown {
                        1
                    } else {
                        -1
                    };
                    self.apply_list_navigation(delta, actions);
                    self.record_swallowed_key(key.physical);
                    actions.push(Action::SwallowKey);
                    return;
                }
                PhysicalKey::Escape => {
                    self.hide_candidates(actions);
                    self.record_swallowed_key(key.physical);
                    actions.push(Action::SwallowKey);
                    return;
                }
                PhysicalKey::Space if self.list_entered => {
                    if let Some(row) = self.candidates.get(self.highlighted).cloned() {
                        self.commit_direct_candidate(row, true, actions);
                        self.record_swallowed_key(key.physical);
                        actions.push(Action::SwallowKey);
                        return;
                    }
                }
                p if p.is_enter() && self.list_entered => {
                    if let Some(row) = self.candidates.get(self.highlighted).cloned() {
                        self.commit_direct_candidate(row, false, actions);
                        self.clear_sentence_context();
                        actions.push(Action::PassThroughKey);
                        return;
                    }
                }
                _ => {
                    if self.list_entered {
                        if let Some(ch) = single_char(key.text.as_deref())
                            .or_else(|| key.physical.numpad_digit(key.modifiers.num_lock))
                        {
                            if ('1'..='5').contains(&ch) {
                                let idx = usize::from((ch as u8) - b'1');
                                if let Some(row) = self.candidates.get(idx).cloned() {
                                    self.commit_direct_candidate(row, false, actions);
                                    self.record_swallowed_key(key.physical);
                                    actions.push(Action::SwallowKey);
                                    return;
                                }
                            }
                        }
                    }
                }
            }
        }

        // Direct layout Backspace: delegate script-aware deletion to UnicodeProcessor.
        if key.physical == PhysicalKey::Backspace {
            let preceding = self.direct_preceding_context(key);
            if !preceding.is_empty() && self.capabilities.can_delete_before_caret {
                if let Some(unicode) = self.unicode.as_deref() {
                    if let Ok(plan) = unicode.chars_to_delete_before_cursor(preceding) {
                        if let Some(delete_utf16) = plan.delete_utf16_before_cursor {
                            if delete_utf16 > 0 {
                                actions.push(Action::DeleteBeforeCaret(delete_utf16));
                                drop_last_utf16(&mut self.direct_preceding, delete_utf16);
                                drop_last_utf16(&mut self.direct_word, delete_utf16);
                                self.refresh_direct_suggestions(key, actions);
                                self.record_swallowed_key(key.physical);
                                actions.push(Action::SwallowKey);
                                return;
                            }
                        }
                    }
                }
            }
            self.clear_direct_context();
            if self.candidates_visible {
                self.hide_candidates(actions);
            }
            actions.push(Action::PassThroughKey);
            return;
        }

        // Map by physical key position + Shift (ignoring Caps Lock and OS layout dead-key status).
        if let Some(mapped) = map_physical_direct_key(layout, key.physical, key.modifiers.shift) {
            // Seed direct_preceding from host surrounding text when editing mid-document.
            if self.direct_preceding.is_empty() {
                if let Some(before) = key.text_before_caret.as_deref() {
                    self.direct_preceding
                        .push_str(tail_bytes(before, MAX_DIRECT_PRECEDING_UTF16 * 3));
                    trim_leading_utf16(&mut self.direct_preceding, MAX_DIRECT_PRECEDING_UTF16);
                }
            }
            let (allow_preeti_ikar, full_preeti) =
                layout.composer_flags(self.settings.bakaman_preeti_ikar_reorder);
            let preceding = self.direct_preceding.clone();

            let compose_result = self
                .unicode
                .as_deref()
                .map(|u| u.compose(&preceding, mapped, allow_preeti_ikar, full_preeti));

            let (delete_utf16, insert_text) = match compose_result {
                Some(Ok(action)) => (action.delete_utf16_before_cursor, action.insert_text),
                Some(Err(_)) | None => {
                    // Graceful fallback when UnicodeProcessor is absent or returns Unsupported:
                    // never leak the internal Preeti hook sentinel into editor text.
                    if mapped == PREETI_HOOK_STR {
                        (0, String::new())
                    } else {
                        (0, mapped.to_owned())
                    }
                }
            };

            let effective_delete = if self.capabilities.can_delete_before_caret {
                delete_utf16
            } else {
                0
            };

            if effective_delete > 0 {
                actions.push(Action::DeleteBeforeCaret(effective_delete));
                drop_last_utf16(&mut self.direct_preceding, effective_delete);
                drop_last_utf16(&mut self.direct_word, effective_delete);
            }
            if !insert_text.is_empty() {
                actions.push(Action::CommitText(insert_text.clone()));
                self.direct_preceding.push_str(&insert_text);
                trim_leading_utf16(&mut self.direct_preceding, MAX_DIRECT_PRECEDING_UTF16);

                if insert_text.chars().all(is_devanagari_word_char) {
                    self.direct_word.push_str(&insert_text);
                } else {
                    if !self.direct_word.is_empty() {
                        let word = std::mem::take(&mut self.direct_word);
                        self.record_direct_word_commit(word, actions);
                    }
                    if insert_text.chars().any(is_sentence_ending_char) {
                        self.clear_sentence_context();
                    }
                }
            }

            self.refresh_direct_suggestions(key, actions);
            self.record_swallowed_key(key.physical);
            actions.push(Action::SwallowKey);
            return;
        }

        // Numpad digits when Nepali digits are requested.
        if let Some(digit) = key.physical.numpad_digit(key.modifiers.num_lock) {
            self.finish_direct_word(actions, false);
            self.emit_digit_action(key.physical, digit, actions);
            return;
        }

        // Any other key (Space, Enter, Tab, arrows, unmapped punctuation, dead key).
        let ends_sentence = key.physical.is_enter()
            || matches!(
                key.physical,
                PhysicalKey::ArrowLeft
                    | PhysicalKey::ArrowRight
                    | PhysicalKey::Home
                    | PhysicalKey::End
            )
            || single_char(key.text.as_deref()).is_some_and(is_sentence_ending_char);

        self.finish_direct_word(actions, ends_sentence);
        actions.push(Action::PassThroughKey);
    }

    fn direct_preceding_context<'a>(&'a self, key: &'a KeyEvent) -> &'a str {
        if !self.direct_preceding.is_empty() {
            &self.direct_preceding
        } else if let Some(before) = key.text_before_caret.as_deref() {
            tail_bytes(before, MAX_DIRECT_PRECEDING_UTF16 * 3)
        } else {
            ""
        }
    }

    fn refresh_direct_suggestions(&mut self, key: &KeyEvent, actions: &mut Vec<Action>) {
        if !self.settings.direct_layout_suggestions {
            return;
        }
        if self.direct_word.is_empty() {
            self.pending_request = None;
            self.hide_candidates(actions);
            return;
        }
        self.list_entered = false;
        self.highlighted = 0;
        let gen = self.bump_generation();
        let req = self.build_suggestion_request(
            InputMode::DevanagariDirect,
            self.direct_word.clone(),
            key.text_before_caret.as_deref(),
            key.text_after_caret.as_deref(),
            gen,
        );
        self.pending_request = Some(PendingRequest {
            generation: gen,
            kind: RequestKind::Direct,
        });
        actions.push(Action::RequestEngine(EngineRequest {
            generation: gen,
            request: req,
        }));
    }

    fn commit_direct_candidate(
        &mut self,
        row: CandidateRow,
        append_space: bool,
        actions: &mut Vec<Action>,
    ) {
        let replace_utf16 =
            if row.kind == CandidateKind::SmartPhrase && self.smart_phrase_replace_utf16 > 0 {
                self.smart_phrase_replace_utf16
            } else {
                utf16_len(&self.direct_word)
            };
        if replace_utf16 > 0 && self.capabilities.can_delete_before_caret {
            actions.push(Action::DeleteBeforeCaret(replace_utf16));
        }
        let mut out = row.text.clone();
        if append_space {
            out.push(' ');
        }
        actions.push(Action::CommitText(out));
        self.hide_candidates(actions);
        self.pending_request = None;
        self.clear_direct_context();
        if row.kind == CandidateKind::Word {
            self.record_direct_word_commit(row.text, actions);
        }
    }

    fn finish_direct_word(&mut self, actions: &mut Vec<Action>, ends_sentence: bool) {
        if !self.direct_word.is_empty() {
            let word = std::mem::take(&mut self.direct_word);
            self.record_direct_word_commit(word, actions);
        }
        self.direct_preceding.clear();
        self.pending_request = None;
        if self.candidates_visible {
            self.hide_candidates(actions);
        }
        if ends_sentence {
            self.clear_sentence_context();
        }
    }

    fn record_direct_word_commit(&mut self, word: String, actions: &mut Vec<Action>) {
        if self.learning_allowed() {
            actions.push(Action::Learn(LearningAction::LearnChoice {
                word: word.clone(),
                previous_word: self.previous_word.clone(),
                roman_input: None,
                is_verbatim: false,
                is_auto_committed: true,
                epoch_day: self.clock.epoch_day,
            }));
        }
        self.record_word_context(word);
    }

    // -------------------------------------------------------------------------
    // Wait / commit helpers for Romanized mode
    // -------------------------------------------------------------------------

    fn pending_romanized_generation(&self) -> Option<u64> {
        match self.pending_request {
            Some(PendingRequest {
                generation,
                kind: RequestKind::Romanized,
            }) => Some(generation),
            _ => None,
        }
    }

    fn start_wait_or_fallback(
        &mut self,
        generation: u64,
        trigger: WaitTrigger,
        actions: &mut Vec<Action>,
    ) {
        if self.settings.engine_wait_timeout_ms == 0 {
            self.pending_request = None;
            self.clear_candidates_only();
            self.candidates_from_engine = false;
            self.complete_wait(trigger, true, actions);
        } else {
            self.pending_wait = Some(PendingWait {
                generation,
                trigger,
            });
            actions.push(Action::WaitForEngine {
                generation,
                timeout_ms: self.settings.engine_wait_timeout_ms,
            });
        }
    }

    fn complete_wait(
        &mut self,
        trigger: WaitTrigger,
        timed_out_or_error: bool,
        actions: &mut Vec<Action>,
    ) {
        match trigger {
            WaitTrigger::Space { physical } => {
                self.finish_romanized_space(physical, timed_out_or_error, actions);
            }
            WaitTrigger::Enter { .. } => {
                self.finish_romanized_passthrough_commit(timed_out_or_error, true, actions);
            }
            WaitTrigger::Tab { .. } => {
                self.finish_romanized_passthrough_commit(timed_out_or_error, false, actions);
            }
            WaitTrigger::Navigate { physical, delta } => {
                if !timed_out_or_error {
                    self.apply_list_navigation(delta, actions);
                } else {
                    self.sync_preedit(actions);
                    self.sync_candidates(actions);
                }
                self.record_swallowed_key(physical);
                actions.push(Action::SwallowKey);
            }
            WaitTrigger::Digit { physical, digit } => {
                self.finish_romanized_digit(physical, digit, timed_out_or_error, actions);
            }
            WaitTrigger::Punctuation { ends_sentence, .. } => {
                self.finish_romanized_passthrough_commit(
                    timed_out_or_error,
                    ends_sentence,
                    actions,
                );
            }
        }
    }

    fn flush_abandoned_wait(&mut self, actions: &mut Vec<Action>) {
        let Some(wait) = self.pending_wait.take() else {
            return;
        };
        if self
            .pending_request
            .is_some_and(|p| p.generation == wait.generation)
        {
            self.pending_request = None;
        }
        self.clear_candidates_only();
        self.candidates_from_engine = false;
        if self.composing.is_empty() {
            return;
        }
        match wait.trigger {
            WaitTrigger::Space { physical } => {
                self.commit_romanized_fallback(true, actions);
                self.record_swallowed_key(physical);
            }
            WaitTrigger::Enter { .. }
            | WaitTrigger::Tab { .. }
            | WaitTrigger::Punctuation { .. }
            | WaitTrigger::Digit { .. } => {
                self.commit_romanized_fallback(false, actions);
            }
            WaitTrigger::Navigate { .. } => {
                self.sync_preedit(actions);
                self.sync_candidates(actions);
            }
        }
    }

    fn finish_romanized_space(
        &mut self,
        physical: PhysicalKey,
        fallback: bool,
        actions: &mut Vec<Action>,
    ) {
        if fallback {
            self.commit_romanized_fallback(true, actions);
        } else if let Some(row) = self.chosen_commit_candidate() {
            let is_auto = !self.list_entered;
            self.commit_romanized_candidate(row, true, is_auto, true, actions);
        } else {
            self.commit_romanized_fallback(true, actions);
        }
        self.record_swallowed_key(physical);
        actions.push(Action::SwallowKey);

        if self.settings.next_word_suggestions {
            self.issue_next_word_request(actions);
        }
    }

    fn finish_romanized_passthrough_commit(
        &mut self,
        fallback: bool,
        ends_sentence: bool,
        actions: &mut Vec<Action>,
    ) {
        if fallback {
            self.commit_romanized_fallback(false, actions);
        } else if let Some(row) = self.chosen_commit_candidate() {
            let is_auto = !self.list_entered;
            // Enter/Tab/punctuation passes through to the app, so text after commit is not ours.
            self.commit_romanized_candidate(row, false, is_auto, false, actions);
        } else {
            self.commit_romanized_fallback(false, actions);
        }
        if ends_sentence {
            self.clear_sentence_context();
        }
        actions.push(Action::PassThroughKey);
    }

    fn finish_romanized_digit(
        &mut self,
        physical: PhysicalKey,
        digit: char,
        fallback: bool,
        actions: &mut Vec<Action>,
    ) {
        if fallback {
            self.commit_romanized_fallback(false, actions);
        } else if let Some(row) = self.chosen_commit_candidate() {
            let is_auto = !self.list_entered;
            self.commit_romanized_candidate(row, false, is_auto, false, actions);
        } else {
            self.commit_romanized_fallback(false, actions);
        }
        self.emit_digit_action(physical, digit, actions);
    }

    fn emit_digit_action(&mut self, physical: PhysicalKey, digit: char, actions: &mut Vec<Action>) {
        if self.settings.nepali_digits {
            if let Some(dev_digit) = ascii_digit_to_devanagari(digit) {
                actions.push(Action::CommitText(dev_digit.to_string()));
                self.record_swallowed_key(physical);
                actions.push(Action::SwallowKey);
                return;
            }
        }
        actions.push(Action::PassThroughKey);
    }

    fn commit_romanized_candidate(
        &mut self,
        row: CandidateRow,
        append_space: bool,
        is_auto_committed: bool,
        arm_restore: bool,
        actions: &mut Vec<Action>,
    ) {
        let roman = std::mem::take(&mut self.composing);
        let composing_utf16 = utf16_len(&roman);
        let extra_delete_utf16 = if row.kind == CandidateKind::SmartPhrase
            && self.smart_phrase_replace_utf16 > composing_utf16
            && self.capabilities.can_delete_before_caret
        {
            self.smart_phrase_replace_utf16 - composing_utf16
        } else {
            0
        };
        let was_restored_once = self.restored_word_once;
        let from_engine = self.candidates_from_engine;

        self.clear_preedit_and_list(actions);

        if extra_delete_utf16 > 0 {
            actions.push(Action::DeleteBeforeCaret(extra_delete_utf16));
        }

        let mut written = row.text.clone();
        if append_space {
            written.push(' ');
        }
        let written_utf16 = utf16_len(&written);
        actions.push(Action::CommitText(written.clone()));

        let prev_before = self.previous_word.clone();
        let prev_prev_before = self.previous_previous_word.clone();

        let learnable = from_engine && row.kind == CandidateKind::Word;
        if learnable && self.learning_allowed() {
            actions.push(Action::Learn(LearningAction::LearnChoice {
                word: row.text.clone(),
                previous_word: prev_before.clone(),
                roman_input: Some(roman.clone()),
                is_verbatim: row.is_verbatim || row.text == roman,
                is_auto_committed,
                epoch_day: self.clock.epoch_day,
            }));
        }

        if row.kind == CandidateKind::Word {
            self.record_word_context(row.text.clone());
        }

        // Arm single-use Backspace restore when we wrote a converted word ourselves.
        if arm_restore
            && !was_restored_once
            && row.kind == CandidateKind::Word
            && row.text != roman
            && self.capabilities.can_delete_before_caret
            && self.capabilities.tracks_caret_moves
        {
            self.restore = Some(RestoreState {
                roman,
                written,
                written_utf16,
                committed_word: row.text,
                previous_word_before_commit: prev_before,
                previous_previous_before_commit: prev_prev_before,
                can_unlearn: learnable,
            });
        } else {
            self.restore = None;
        }
    }

    fn commit_romanized_verbatim_escape(&mut self, actions: &mut Vec<Action>) {
        let roman = std::mem::take(&mut self.composing);
        let had_non_verbatim_top = self
            .default_commit_index()
            .and_then(|i| self.candidates.get(i))
            .is_some_and(|c| c.kind == CandidateKind::Word && c.text != roman);
        let from_engine = self.candidates_from_engine;

        self.clear_preedit_and_list(actions);
        actions.push(Action::CommitText(roman.clone()));

        if from_engine && had_non_verbatim_top && self.learning_allowed() {
            actions.push(Action::Learn(LearningAction::LearnChoice {
                word: roman.clone(),
                previous_word: self.previous_word.clone(),
                roman_input: Some(roman.clone()),
                is_verbatim: true,
                is_auto_committed: false,
                epoch_day: self.clock.epoch_day,
            }));
        }

        self.record_word_context(roman);
        self.restore = None;
    }

    fn commit_romanized_fallback(&mut self, append_space: bool, actions: &mut Vec<Action>) {
        let mut roman = std::mem::take(&mut self.composing);
        let word_for_context = roman.clone();
        self.clear_preedit_and_list(actions);
        if append_space {
            roman.push(' ');
        }
        actions.push(Action::CommitText(roman));
        if !word_for_context.is_empty() {
            self.record_word_context(word_for_context);
        }
        self.restore = None;
    }

    fn commit_shown_preedit(&mut self, actions: &mut Vec<Action>) {
        let roman = std::mem::take(&mut self.composing);
        let shown = if self.shown_preedit.is_empty() {
            roman
        } else {
            self.shown_preedit.clone()
        };
        self.clear_preedit_and_list(actions);
        if !shown.is_empty() {
            actions.push(Action::CommitText(shown.clone()));
            self.record_word_context(shown);
        }
        self.restore = None;
    }

    fn clear_preedit_and_list(&mut self, actions: &mut Vec<Action>) {
        self.pending_request = None;
        self.pending_wait = None;
        self.bump_generation();
        if !self.shown_preedit.is_empty() {
            self.shown_preedit.clear();
            actions.push(Action::ClearPreedit);
        }
        self.hide_candidates(actions);
        self.restored_showing_roman = false;
        self.restored_word_once = false;
    }

    fn chosen_commit_candidate(&self) -> Option<CandidateRow> {
        if self.list_entered {
            self.candidates.get(self.highlighted).cloned()
        } else {
            self.default_commit_index()
                .and_then(|i| self.candidates.get(i))
                .cloned()
        }
    }

    /// Default candidate index for implicit commits (Space / Enter / Tab / digit / punctuation).
    ///
    /// Respects the engine's `auto_commit_index` (so rejected words, shortcuts, and
    /// exact-typed offensive words with `auto_commit_index == None` stay verbatim on Space)
    /// and never selects a `SmartPhrase`, `Date`, or `DevanagariDigit` automatically.
    fn default_commit_index(&self) -> Option<usize> {
        if let Some(idx) = self.auto_commit_index {
            if self
                .candidates
                .get(idx)
                .is_some_and(|c| c.kind == CandidateKind::Word)
            {
                return Some(idx);
            }
        }
        self.candidates
            .first()
            .filter(|c| c.kind == CandidateKind::Word && c.is_verbatim)
            .map(|_| 0)
    }

    fn apply_engine_response(&mut self, resp: SuggestionResponse) {
        let limit = usize::from(self.settings.max_candidates.clamp(1, 16));
        self.candidates = resp
            .candidates
            .into_iter()
            .take(limit)
            .map(|c| CandidateRow {
                text: c.text,
                secondary_text: c.secondary_text,
                kind: c.kind,
                is_verbatim: c.is_verbatim,
                is_removable: c.is_eligible_for_user_removal,
            })
            .collect();
        self.smart_phrase_replace_utf16 = resp.smart_phrase_replace_utf16;
        self.auto_commit_index = resp.auto_commit_index.map(usize::from);
        self.candidates_from_engine = true;
        self.list_entered = false;
        self.highlighted = self.default_commit_index().unwrap_or(0);
    }

    fn apply_list_navigation(&mut self, delta: i8, actions: &mut Vec<Action>) {
        if self.candidates.is_empty() {
            return;
        }
        let len = self.candidates.len();
        if delta > 0 {
            self.highlighted = (self.highlighted + 1) % len;
        } else {
            self.highlighted = if self.highlighted == 0 {
                len - 1
            } else {
                self.highlighted - 1
            };
        }
        self.list_entered = true;
        self.restored_showing_roman = false;
        if !self.composing.is_empty() {
            self.sync_preedit(actions);
        }
        self.sync_candidates(actions);
    }

    fn desired_preedit(&self) -> String {
        if self.composing.is_empty() {
            return String::new();
        }
        if self.restored_showing_roman || self.settings.inline_display == InlineDisplay::Roman {
            return self.composing.clone();
        }
        // InlineDisplay::Nepali: show Roman letters while the latest lookup is still in flight
        // so every keystroke echoes at once; switch to the highlighted candidate once answered.
        if self.pending_romanized_generation().is_some() {
            return self.composing.clone();
        }
        if self.list_entered {
            if let Some(row) = self.candidates.get(self.highlighted) {
                return row.text.clone();
            }
        } else if let Some(idx) = self.default_commit_index() {
            if let Some(row) = self.candidates.get(idx) {
                return row.text.clone();
            }
        }
        self.composing.clone()
    }

    fn sync_preedit(&mut self, actions: &mut Vec<Action>) {
        let next = self.desired_preedit();
        if next.is_empty() {
            if !self.shown_preedit.is_empty() {
                self.shown_preedit.clear();
                actions.push(Action::ClearPreedit);
            }
        } else if next != self.shown_preedit {
            let caret_utf16 = utf16_len(&next);
            self.shown_preedit = next.clone();
            actions.push(Action::SetPreedit {
                text: next,
                caret_utf16,
            });
        }
    }

    fn sync_candidates(&mut self, actions: &mut Vec<Action>) {
        if !self.candidates.is_empty() {
            let highlighted = self.highlighted.min(self.candidates.len() - 1);
            self.highlighted = highlighted;
            let list = CandidateList {
                rows: self.candidates.clone(),
                highlighted,
                roman: self.composing.clone(),
                entered: self.list_entered,
            };
            if self.candidates_visible {
                actions.push(Action::UpdateCandidates(list));
            } else {
                self.candidates_visible = true;
                actions.push(Action::ShowCandidates(list));
            }
        } else if self.candidates_visible {
            self.candidates_visible = false;
            actions.push(Action::HideCandidates);
        }
    }

    fn clear_candidates_only(&mut self) {
        self.candidates.clear();
        self.smart_phrase_replace_utf16 = 0;
        self.auto_commit_index = None;
        self.highlighted = 0;
        self.list_entered = false;
    }

    fn hide_candidates(&mut self, actions: &mut Vec<Action>) {
        self.clear_candidates_only();
        self.candidates_from_engine = false;
        if self.candidates_visible {
            self.candidates_visible = false;
            actions.push(Action::HideCandidates);
        }
    }

    fn issue_romanized_request(&mut self, key: &KeyEvent, actions: &mut Vec<Action>) -> u64 {
        let gen = self.bump_generation();
        let req = self.build_suggestion_request(
            InputMode::RomanizedNepali,
            self.composing.clone(),
            key.text_before_caret.as_deref(),
            key.text_after_caret.as_deref(),
            gen,
        );
        actions.push(Action::RequestEngine(EngineRequest {
            generation: gen,
            request: req,
        }));
        gen
    }

    fn issue_next_word_request(&mut self, actions: &mut Vec<Action>) {
        if self.previous_word.is_none() {
            return;
        }
        let gen = self.bump_generation();
        let mut before = String::new();
        if let Some(pp) = self.previous_previous_word.as_deref() {
            before.push_str(pp);
            before.push(' ');
        }
        if let Some(prev) = self.previous_word.as_deref() {
            before.push_str(prev);
            before.push(' ');
        }

        let req = self.build_suggestion_request(
            InputMode::RomanizedNepali,
            String::new(),
            Some(&before),
            None,
            gen,
        );
        self.pending_request = Some(PendingRequest {
            generation: gen,
            kind: RequestKind::NextWord,
        });
        actions.push(Action::RequestEngine(EngineRequest {
            generation: gen,
            request: req,
        }));
    }

    fn build_suggestion_request(
        &self,
        mode: InputMode,
        composing: String,
        host_before: Option<&str>,
        host_after: Option<&str>,
        generation: u64,
    ) -> SuggestionRequest {
        let text_before_cursor = if let Some(before) = host_before {
            let mut combined = tail_bytes(before, MAX_BEFORE_CONTEXT_BYTES).to_owned();
            if !composing.is_empty() && !combined.ends_with(&composing) {
                combined.push_str(&composing);
                combined = tail_bytes(&combined, MAX_BEFORE_CONTEXT_BYTES).to_owned();
            }
            combined
        } else {
            let mut built = String::new();
            if let Some(pp) = self.previous_previous_word.as_deref() {
                built.push_str(pp);
                built.push(' ');
            }
            if let Some(p) = self.previous_word.as_deref() {
                built.push_str(p);
                built.push(' ');
            }
            built.push_str(&composing);
            tail_bytes(&built, MAX_BEFORE_CONTEXT_BYTES).to_owned()
        };

        let text_after_cursor = host_after
            .map(|after| head_bytes(after, MAX_AFTER_CONTEXT_BYTES).to_owned())
            .unwrap_or_default();

        let (privacy, can_use_personal_data) = if self.learning_allowed() {
            (PrivacyMode::Normal, self.settings.use_personal_data)
        } else {
            (PrivacyMode::PrivateSession, false)
        };

        let transliteration_mode = match self.active_mode {
            TypingMode::RomanizedNepaliOnly => TransliterationMode::NepaliOnly,
            _ => TransliterationMode::BilingualMixed,
        };

        SuggestionRequest {
            mode,
            composing,
            text_before_cursor,
            text_after_cursor,
            previous_word: self.previous_word.clone(),
            previous_previous_word: self.previous_previous_word.clone(),
            max_candidates: self.settings.max_candidates.clamp(1, 16),
            privacy,
            can_use_personal_data,
            field: FieldPolicy {
                allow_auto_commit: mode == InputMode::RomanizedNepali,
                allow_suggestions: true,
                allow_language_model: true,
                allow_possibly_offensive: self.settings.allow_possibly_offensive,
                autocorrect_opt_in: self.settings.autocorrect_opt_in,
                devanagari_digit_candidate: self.settings.nepali_digits,
                transliteration_mode,
            },
            epoch_day: self.clock.epoch_day,
            generation,
        }
    }

    // -------------------------------------------------------------------------
    // Mode switching, privacy, context, and buffer hygiene
    // -------------------------------------------------------------------------

    fn toggle_nepali_english(&mut self, actions: &mut Vec<Action>) {
        if !self.composing.is_empty() {
            self.commit_shown_preedit(actions);
        } else if self.candidates_visible {
            self.hide_candidates(actions);
        }
        self.clear_direct_context();
        self.restore = None;

        if self.active_mode.is_english() {
            self.active_mode = self.last_nepali_mode;
        } else {
            self.last_nepali_mode = self.active_mode;
            self.active_mode = TypingMode::English;
        }
        if !self.field_kind.defaults_to_english() {
            self.settings.mode = self.active_mode;
        }
        actions.push(Action::ModeChanged(self.active_mode));
    }

    const fn learning_allowed(&self) -> bool {
        !self.is_silent() && !self.private_session && self.settings.learning_enabled
    }

    fn record_word_context(&mut self, word: String) {
        self.previous_previous_word = self.previous_word.take();
        self.previous_word = Some(word);
    }

    fn clear_sentence_context(&mut self) {
        self.previous_word = None;
        self.previous_previous_word = None;
    }

    fn clear_direct_context(&mut self) {
        self.direct_preceding.clear();
        self.direct_word.clear();
    }

    fn invalidate_after_cursor_jump(&mut self) {
        self.restore = None;
        self.pending_request = None;
        self.pending_wait = None;
        self.bump_generation();
        self.clear_direct_context();
        self.clear_sentence_context();
    }

    fn wipe_all_buffers(&mut self) {
        self.composing.clear();
        self.composing.shrink_to_fit();
        self.shown_preedit.clear();
        self.shown_preedit.shrink_to_fit();
        self.candidates.clear();
        self.candidates.shrink_to_fit();
        self.smart_phrase_replace_utf16 = 0;
        self.auto_commit_index = None;
        self.highlighted = 0;
        self.list_entered = false;
        self.candidates_visible = false;
        self.candidates_from_engine = false;
        self.restored_showing_roman = false;
        self.restored_word_once = false;
        self.pending_request = None;
        self.pending_wait = None;
        self.restore = None;
        self.previous_word = None;
        self.previous_previous_word = None;
        self.direct_preceding.clear();
        self.direct_preceding.shrink_to_fit();
        self.direct_word.clear();
        self.direct_word.shrink_to_fit();
        self.swallowed_keys.clear();
        self.bump_generation();
    }

    fn bump_generation(&mut self) -> u64 {
        let gen = self.next_generation;
        self.next_generation = self.next_generation.wrapping_add(1);
        if self.next_generation == 0 {
            self.next_generation = 1;
        }
        gen
    }

    fn record_swallowed_key(&mut self, key: PhysicalKey) {
        if !self.swallowed_keys.contains(&key) {
            if self.swallowed_keys.len() >= MAX_SWALLOWED_KEYS {
                self.swallowed_keys.remove(0);
            }
            self.swallowed_keys.push(key);
        }
    }

    fn take_swallowed_key(&mut self, key: PhysicalKey) -> bool {
        if let Some(pos) = self.swallowed_keys.iter().position(|&k| k == key) {
            self.swallowed_keys.swap_remove(pos);
            true
        } else {
            false
        }
    }
}

// -----------------------------------------------------------------------------
// Pure string / UTF-16 helpers (32-bit safe, zero panics)
// -----------------------------------------------------------------------------

/// Counts UTF-16 code units in `text`, saturating at `u32::MAX`.
pub(crate) fn utf16_len(text: &str) -> u32 {
    u32::try_from(text.encode_utf16().count()).unwrap_or(u32::MAX)
}

fn single_char(text: Option<&str>) -> Option<char> {
    let s = text?;
    let mut chars = s.chars();
    let ch = chars.next()?;
    if chars.next().is_none() {
        Some(ch)
    } else {
        None
    }
}

fn is_sentence_ending_char(ch: char) -> bool {
    matches!(ch, '.' | '?' | '!' | '\u{0964}' | '\u{0965}' | '\n' | '\r')
}

fn is_devanagari_word_char(ch: char) -> bool {
    let cp = ch as u32;
    // Devanagari letters, combining marks, virama, nukta (excluding danda U+0964..U+0965
    // and digits U+0966..U+096F), plus Devanagari Extended and ZWJ/ZWNJ joiners.
    matches!(
        cp,
        0x0900..=0x0963 | 0x0970..=0x097F | 0xA8E0..=0xA8FF | 0x200C | 0x200D
    )
}

fn tail_bytes(s: &str, max_bytes: usize) -> &str {
    if s.len() <= max_bytes {
        return s;
    }
    let mut start = s.len() - max_bytes;
    while start < s.len() && !s.is_char_boundary(start) {
        start += 1;
    }
    &s[start..]
}

fn head_bytes(s: &str, max_bytes: usize) -> &str {
    if s.len() <= max_bytes {
        return s;
    }
    let mut end = max_bytes;
    while end > 0 && !s.is_char_boundary(end) {
        end -= 1;
    }
    &s[..end]
}

fn drop_last_utf16(buf: &mut String, units: u32) {
    let mut remaining = units;
    while remaining > 0 {
        let Some(ch) = buf.pop() else {
            break;
        };
        let w = u32::try_from(ch.len_utf16()).unwrap_or(1);
        remaining = remaining.saturating_sub(w);
    }
}

fn trim_leading_utf16(buf: &mut String, max_units: usize) {
    let total: usize = buf.encode_utf16().count();
    if total <= max_units {
        return;
    }
    let mut to_drop = total - max_units;
    let mut byte_idx = 0;
    for ch in buf.chars() {
        let w = ch.len_utf16();
        byte_idx += ch.len_utf8();
        if w >= to_drop {
            break;
        }
        to_drop -= w;
    }
    buf.drain(..byte_idx);
}
