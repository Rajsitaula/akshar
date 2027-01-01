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

//! Non-mutating key-disposition mirror for TSF `OnTestKeyDown` / `OnTestKeyUp`.
//!
//! `akshar-session`'s `Session::handle(Key)` mutates internal state directly and
//! currently exposes no `test_key(&self, &KeyEvent)` method. Because TSF calls
//! `OnTestKeyDown` as a dry-run query before `OnKeyDown`, this module tracks the
//! non-text state required to predict `SwallowKey` vs `PassThroughKey` (and
//! whether a pass-through key commits an open composition/list first) without
//! mutating `Session`.

use std::fmt;

use akshar_core::{AksharEngine, CandidateKind};
use akshar_session::{
    map_physical_direct_key, Action, HostCapabilities, KeyEvent, KeyPhase, PhysicalKey, Session,
    SessionSettings, TypingMode, MAX_COMPOSING_CHARS,
};

const MAX_DIRECT_PRECEDING_UTF16: usize = 32;
const MAX_SWALLOWED_TRACKED: usize = 16;

/// Result of a non-mutating `TestKey` query.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct KeyTestOutcome {
    /// Mirrors whether `ProcessKey` will emit `Action::SwallowKey` (`true`) or
    /// `Action::PassThroughKey` (`false`).
    pub swallow: bool,
    /// True when `swallow == false`, yet `ProcessKey` will emit visible edits
    /// (`ClearPreedit`, `CommitText`, or `HideCandidates`) before passing the key
    /// through (e.g. Enter, Tab, punctuation, arrows, or Ctrl shortcuts while composing).
    pub commits_before_passthrough: bool,
}

/// Shadow state synchronized with one `akshar_session::Session` after every event.
///
/// `Debug` redacts all text buffers.
#[derive(Default, Clone)]
pub struct SessionShadow {
    pub capabilities: HostCapabilities,
    pub composing_roman: String,
    pub candidates_visible: bool,
    pub list_entered: bool,
    pub candidate_count: usize,
    pub last_candidate_kinds: Vec<(String, CandidateKind)>,
    pub restored_word_once: bool,
    pub restore_written: Option<String>,
    pub direct_preceding: String,
    pub swallowed_keys: Vec<PhysicalKey>,
}

impl fmt::Debug for SessionShadow {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("SessionShadow")
            .field("capabilities", &self.capabilities)
            .field("composing_len", &self.composing_roman.len())
            .field("candidates_visible", &self.candidates_visible)
            .field("list_entered", &self.list_entered)
            .field("candidate_count", &self.candidate_count)
            .field("restored_word_once", &self.restored_word_once)
            .field("has_restore", &self.restore_written.is_some())
            .field("direct_preceding_len", &self.direct_preceding.len())
            .field("swallowed_count", &self.swallowed_keys.len())
            .finish()
    }
}

impl SessionShadow {
    /// Clears all ephemeral per-focus buffers (called on FocusIn, FocusOut, silent focus).
    pub fn wipe(&mut self) {
        self.composing_roman.clear();
        self.candidates_visible = false;
        self.list_entered = false;
        self.candidate_count = 0;
        self.last_candidate_kinds.clear();
        self.restored_word_once = false;
        self.restore_written = None;
        self.direct_preceding.clear();
        self.swallowed_keys.clear();
    }

    /// Updates shadow state after a focus or context change.
    pub fn on_focus_in(&mut self, caps: HostCapabilities) {
        self.wipe();
        self.capabilities = caps;
    }

    pub fn on_update_context(&mut self, caps: HostCapabilities, is_silent: bool) {
        self.capabilities = caps;
        if is_silent {
            self.wipe();
        } else if !caps.can_delete_before_caret || !caps.tracks_caret_moves {
            self.restore_written = None;
        }
    }

    pub fn on_caret_moved(&mut self) {
        self.composing_roman.clear();
        self.candidates_visible = false;
        self.list_entered = false;
        self.candidate_count = 0;
        self.last_candidate_kinds.clear();
        self.restored_word_once = false;
        self.restore_written = None;
        self.direct_preceding.clear();
    }

    /// Records the exact effect of one `Session::handle` call and its returned actions.
    pub fn observe_actions(
        &mut self,
        session: &Session,
        key: Option<&KeyEvent>,
        actions: &[Action],
        was_composing: bool,
        had_restore: bool,
    ) {
        let prev_roman = self.composing_roman.clone();
        let prev_restored_once = self.restored_word_once;
        let prev_list_entered = self.list_entered;
        let prev_candidates = self.last_candidate_kinds.clone();

        let mut committed_text: Option<&str> = None;
        let mut deleted_utf16: u32 = 0;
        let mut saw_swallow = false;
        let mut saw_wait = false;

        for act in actions {
            match act {
                Action::ShowCandidates(list) | Action::UpdateCandidates(list) => {
                    self.candidates_visible = true;
                    self.list_entered = list.entered;
                    self.candidate_count = list.rows.len();
                    self.last_candidate_kinds =
                        list.rows.iter().map(|r| (r.text.clone(), r.kind)).collect();
                    if !list.roman.is_empty() {
                        self.composing_roman = list.roman.clone();
                    }
                }
                Action::HideCandidates => {
                    self.candidates_visible = false;
                    self.list_entered = false;
                    self.candidate_count = 0;
                    self.last_candidate_kinds.clear();
                }
                Action::ClearPreedit => {
                    self.composing_roman.clear();
                    self.restored_word_once = false;
                }
                Action::SetPreedit { text, .. } => {
                    if session.is_composing() && self.composing_roman.is_empty() {
                        self.composing_roman = text.clone();
                    }
                }
                Action::CommitText(t) => {
                    committed_text = Some(t.as_str());
                }
                Action::DeleteBeforeCaret(n) => {
                    deleted_utf16 = deleted_utf16.saturating_add(*n);
                }
                Action::SwallowKey => {
                    saw_swallow = true;
                }
                Action::WaitForEngine { .. } => {
                    saw_wait = true;
                }
                Action::ModeChanged(_) => {
                    self.restore_written = None;
                    self.restored_word_once = false;
                    self.direct_preceding.clear();
                }
                _ => {}
            }
        }

        if !session.is_composing() {
            self.composing_roman.clear();
            self.restored_word_once = false;
        }

        // WaitForEngine defers commit/swallow to the followup batch.
        if saw_wait {
            return;
        }

        if let Some(k) = key {
            match k.phase {
                KeyPhase::Release => {
                    if saw_swallow {
                        if let Some(pos) = self.swallowed_keys.iter().position(|p| *p == k.physical)
                        {
                            self.swallowed_keys.remove(pos);
                        }
                    }
                }
                KeyPhase::Press => {
                    if saw_swallow {
                        if self.swallowed_keys.len() >= MAX_SWALLOWED_TRACKED {
                            self.swallowed_keys.remove(0);
                        }
                        self.swallowed_keys.push(k.physical);
                    }

                    // Keep Romanized composing text accurate even before engine answers.
                    if session.active_mode().is_romanized() && !k.modifiers.has_shortcut() {
                        if k.physical == PhysicalKey::Backspace && was_composing {
                            self.composing_roman = prev_roman.clone();
                            self.composing_roman.pop();
                            self.list_entered = false;
                            self.restored_word_once = false;
                        } else if let Some(ch) = single_char(k.text.as_deref()) {
                            if ch.is_ascii_alphabetic()
                                && !k.is_dead_key
                                && !k.modifiers.alt_gr
                                && saw_swallow
                            {
                                self.composing_roman = prev_roman.clone();
                                if self.composing_roman.chars().count() < MAX_COMPOSING_CHARS {
                                    self.composing_roman.push(ch);
                                }
                                self.list_entered = false;
                                self.restored_word_once = false;
                            }
                        }
                    }

                    // Mirror exact `Session::commit_romanized_candidate` arm_restore rules.
                    if session.active_mode().is_romanized() {
                        let is_backspace_restore = k.physical == PhysicalKey::Backspace
                            && !was_composing
                            && had_restore
                            && saw_swallow
                            && session.is_composing();

                        if is_backspace_restore {
                            self.restore_written = None;
                            self.list_entered = false;
                            self.restored_word_once = true;
                        } else if was_composing && !session.is_composing() {
                            let is_space_commit = k.physical == PhysicalKey::Space;
                            let is_digit_pick = prev_list_entered
                                && single_char(k.text.as_deref())
                                    .or_else(|| k.physical.numpad_digit(k.modifiers.num_lock))
                                    .is_some_and(|ch| ('1'..='5').contains(&ch))
                                && saw_swallow;
                            let arm_restore = is_space_commit || is_digit_pick;

                            if arm_restore
                                && !prev_restored_once
                                && self.capabilities.can_delete_before_caret
                                && self.capabilities.tracks_caret_moves
                            {
                                if let Some(written) = committed_text {
                                    let word = if is_space_commit {
                                        written.strip_suffix(' ').unwrap_or(written)
                                    } else {
                                        written
                                    };
                                    let is_word_kind = prev_candidates
                                        .iter()
                                        .find(|(t, _)| t == word)
                                        .is_none_or(|(_, kind)| *kind == CandidateKind::Word);
                                    if is_word_kind && !word.is_empty() && word != prev_roman {
                                        self.restore_written = Some(written.to_owned());
                                    } else {
                                        self.restore_written = None;
                                    }
                                } else {
                                    self.restore_written = None;
                                }
                            } else {
                                self.restore_written = None;
                            }
                        } else if !k.physical.is_modifier() {
                            self.restore_written = None;
                        }
                    } else {
                        self.restore_written = None;
                    }

                    // Track direct layout preceding text for Backspace script-aware deletion.
                    if session.active_mode().is_direct() {
                        if k.modifiers.has_shortcut() || k.modifiers.alt_gr {
                            self.direct_preceding.clear();
                        } else if deleted_utf16 > 0 || committed_text.is_some() {
                            if self.direct_preceding.is_empty() {
                                if let Some(before) = k.text_before_caret.as_deref() {
                                    self.direct_preceding.push_str(tail_bytes(
                                        before,
                                        MAX_DIRECT_PRECEDING_UTF16 * 3,
                                    ));
                                    trim_leading_utf16(
                                        &mut self.direct_preceding,
                                        MAX_DIRECT_PRECEDING_UTF16,
                                    );
                                }
                            }
                            if deleted_utf16 > 0 {
                                drop_last_utf16(&mut self.direct_preceding, deleted_utf16);
                            }
                            if let Some(inserted) = committed_text {
                                self.direct_preceding.push_str(inserted);
                                trim_leading_utf16(
                                    &mut self.direct_preceding,
                                    MAX_DIRECT_PRECEDING_UTF16,
                                );
                            }
                        } else if !saw_swallow && !k.physical.is_modifier() {
                            self.direct_preceding.clear();
                        }
                    } else {
                        self.direct_preceding.clear();
                    }
                }
            }
        } else if let Some(written) = committed_text {
            // Candidate clicked while composing arms restore if it converted a word.
            if was_composing
                && !session.is_composing()
                && !prev_restored_once
                && session.active_mode().is_romanized()
                && self.capabilities.can_delete_before_caret
                && self.capabilities.tracks_caret_moves
            {
                let is_word_kind = prev_candidates
                    .iter()
                    .find(|(t, _)| t == written)
                    .is_none_or(|(_, kind)| *kind == CandidateKind::Word);
                if is_word_kind && written != prev_roman {
                    self.restore_written = Some(written.to_owned());
                } else {
                    self.restore_written = None;
                }
            }
        }
    }

    /// Predicts `TestKey` without mutating `session`.
    pub fn predict_key(
        &self,
        session: &Session,
        settings: &SessionSettings,
        engine: &AksharEngine,
        key: &KeyEvent,
    ) -> KeyTestOutcome {
        if key.phase == KeyPhase::Release {
            return KeyTestOutcome {
                swallow: self.swallowed_keys.contains(&key.physical),
                commits_before_passthrough: false,
            };
        }

        if session.is_silent() {
            return KeyTestOutcome {
                swallow: false,
                commits_before_passthrough: false,
            };
        }

        if key.physical.is_modifier() {
            return KeyTestOutcome {
                swallow: false,
                commits_before_passthrough: false,
            };
        }

        if let Some(shortcut) = settings.mode_switch_shortcut {
            if shortcut.matches(key.physical, key.modifiers) {
                return KeyTestOutcome {
                    swallow: true,
                    commits_before_passthrough: false,
                };
            }
        }

        match session.active_mode() {
            TypingMode::English => KeyTestOutcome {
                swallow: false,
                commits_before_passthrough: false,
            },
            TypingMode::RomanizedMixed | TypingMode::RomanizedNepaliOnly => {
                self.predict_romanized(session, settings, key)
            }
            TypingMode::Direct(layout) => self.predict_direct(layout, settings, engine, key),
        }
    }

    fn predict_romanized(
        &self,
        session: &Session,
        settings: &SessionSettings,
        key: &KeyEvent,
    ) -> KeyTestOutcome {
        let composing = session.is_composing();
        let has_ui = composing || self.candidates_visible;

        if key.modifiers.has_shortcut() || key.is_dead_key {
            return KeyTestOutcome {
                swallow: false,
                commits_before_passthrough: has_ui,
            };
        }

        if key.physical == PhysicalKey::Space {
            if composing
                || (self.candidates_visible && self.list_entered && self.candidate_count > 0)
            {
                return KeyTestOutcome {
                    swallow: true,
                    commits_before_passthrough: false,
                };
            }
            return KeyTestOutcome {
                swallow: false,
                commits_before_passthrough: self.candidates_visible,
            };
        }

        if key.physical.is_enter() {
            return KeyTestOutcome {
                swallow: false,
                commits_before_passthrough: has_ui,
            };
        }

        if key.physical == PhysicalKey::Tab {
            if composing {
                return KeyTestOutcome {
                    swallow: false,
                    commits_before_passthrough: true,
                };
            }
            if self.candidates_visible && self.list_entered && self.candidate_count > 0 {
                return KeyTestOutcome {
                    swallow: true,
                    commits_before_passthrough: false,
                };
            }
            return KeyTestOutcome {
                swallow: false,
                commits_before_passthrough: self.candidates_visible,
            };
        }

        if key.physical == PhysicalKey::Escape {
            return KeyTestOutcome {
                swallow: has_ui,
                commits_before_passthrough: false,
            };
        }

        if key.physical == PhysicalKey::Backspace {
            if composing {
                return KeyTestOutcome {
                    swallow: true,
                    commits_before_passthrough: false,
                };
            }
            let can_restore = !key.repeat
                && self.capabilities.can_delete_before_caret
                && self.capabilities.tracks_caret_moves
                && self.restore_written.as_deref().is_some_and(|written| {
                    key.text_before_caret
                        .as_deref()
                        .is_none_or(|before| before.ends_with(written))
                });
            return KeyTestOutcome {
                swallow: can_restore,
                commits_before_passthrough: !can_restore && self.candidates_visible,
            };
        }

        if matches!(key.physical, PhysicalKey::ArrowUp | PhysicalKey::ArrowDown) {
            let swallow = composing || (self.candidates_visible && self.candidate_count > 0);
            return KeyTestOutcome {
                swallow,
                commits_before_passthrough: false,
            };
        }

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
        ) || key.modifiers.alt_gr
        {
            return KeyTestOutcome {
                swallow: false,
                commits_before_passthrough: has_ui,
            };
        }

        let text_char = single_char(key.text.as_deref())
            .or_else(|| key.physical.numpad_digit(key.modifiers.num_lock));

        if let Some(ch) = text_char {
            if ch.is_ascii_alphabetic() {
                if self.composing_roman.chars().count() >= MAX_COMPOSING_CHARS {
                    return KeyTestOutcome {
                        swallow: false,
                        commits_before_passthrough: true,
                    };
                }
                return KeyTestOutcome {
                    swallow: true,
                    commits_before_passthrough: false,
                };
            }

            if ch.is_ascii_digit() {
                if (composing || self.candidates_visible)
                    && self.list_entered
                    && ('1'..='5').contains(&ch)
                {
                    let idx = usize::from((ch as u8) - b'1');
                    if idx < self.candidate_count {
                        return KeyTestOutcome {
                            swallow: true,
                            commits_before_passthrough: false,
                        };
                    }
                }
                return KeyTestOutcome {
                    swallow: settings.nepali_digits,
                    commits_before_passthrough: !settings.nepali_digits && has_ui,
                };
            }
        }

        KeyTestOutcome {
            swallow: false,
            commits_before_passthrough: has_ui,
        }
    }

    fn predict_direct(
        &self,
        layout: akshar_session::DirectLayout,
        settings: &SessionSettings,
        engine: &AksharEngine,
        key: &KeyEvent,
    ) -> KeyTestOutcome {
        if key.modifiers.has_shortcut() || key.modifiers.alt_gr {
            return KeyTestOutcome {
                swallow: false,
                commits_before_passthrough: self.candidates_visible,
            };
        }

        if self.candidates_visible && self.candidate_count > 0 {
            match key.physical {
                PhysicalKey::ArrowDown | PhysicalKey::ArrowUp | PhysicalKey::Escape => {
                    return KeyTestOutcome {
                        swallow: true,
                        commits_before_passthrough: false,
                    };
                }
                PhysicalKey::Space if self.list_entered => {
                    return KeyTestOutcome {
                        swallow: true,
                        commits_before_passthrough: false,
                    };
                }
                p if p.is_enter() && self.list_entered => {
                    return KeyTestOutcome {
                        swallow: false,
                        commits_before_passthrough: true,
                    };
                }
                _ if self.list_entered => {
                    if let Some(ch) = single_char(key.text.as_deref())
                        .or_else(|| key.physical.numpad_digit(key.modifiers.num_lock))
                    {
                        if ('1'..='5').contains(&ch)
                            && usize::from((ch as u8) - b'1') < self.candidate_count
                        {
                            return KeyTestOutcome {
                                swallow: true,
                                commits_before_passthrough: false,
                            };
                        }
                    }
                }
                _ => {}
            }
        }

        if key.physical == PhysicalKey::Backspace {
            let preceding = if !self.direct_preceding.is_empty() {
                self.direct_preceding.as_str()
            } else if let Some(before) = key.text_before_caret.as_deref() {
                tail_bytes(before, MAX_DIRECT_PRECEDING_UTF16 * 3)
            } else {
                ""
            };
            if !preceding.is_empty() && self.capabilities.can_delete_before_caret {
                if let Ok(plan) = engine.delete_before_cursor(preceding) {
                    if plan.delete_utf16_before_cursor.is_some_and(|n| n > 0) {
                        return KeyTestOutcome {
                            swallow: true,
                            commits_before_passthrough: false,
                        };
                    }
                }
            }
            return KeyTestOutcome {
                swallow: false,
                commits_before_passthrough: self.candidates_visible,
            };
        }

        if map_physical_direct_key(layout, key.physical, key.modifiers.shift).is_some() {
            return KeyTestOutcome {
                swallow: true,
                commits_before_passthrough: false,
            };
        }

        if key.physical.numpad_digit(key.modifiers.num_lock).is_some() {
            return KeyTestOutcome {
                swallow: settings.nepali_digits,
                commits_before_passthrough: !settings.nepali_digits && self.candidates_visible,
            };
        }

        KeyTestOutcome {
            swallow: false,
            commits_before_passthrough: self.candidates_visible,
        }
    }
}

fn single_char(text: Option<&str>) -> Option<char> {
    let s = text?;
    let mut chars = s.chars();
    let first = chars.next()?;
    if chars.next().is_some() {
        None
    } else {
        Some(first)
    }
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

fn trim_leading_utf16(s: &mut String, max_utf16: usize) {
    let mut total: usize = s.chars().map(char::len_utf16).sum();
    if total <= max_utf16 {
        return;
    }
    let mut drop_bytes = 0usize;
    for (idx, ch) in s.char_indices() {
        if total <= max_utf16 {
            drop_bytes = idx;
            break;
        }
        total = total.saturating_sub(ch.len_utf16());
        drop_bytes = idx + ch.len_utf8();
    }
    if drop_bytes > 0 {
        s.drain(..drop_bytes);
    }
}

fn drop_last_utf16(s: &mut String, mut n_utf16: u32) {
    while n_utf16 > 0 {
        let Some(ch) = s.pop() else {
            break;
        };
        n_utf16 = n_utf16.saturating_sub(u32::try_from(ch.len_utf16()).unwrap_or(1));
    }
}
