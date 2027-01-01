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

//! Pure TSF edit planner and `OwnedRange` verification state machine.
//!
//! Safety invariants (matching Microsoft TSF best practices):
//! - Before updating a composition range or deleting before the caret for Backspace
//!   restore, verify the live document text via `GetText` matches what we expect.
//! - Backspace restore deletion is only attempted when the context actually supports
//!   reading and replacing text (`supports_read_replace == true`).
//! - Never retry a failed mutation: if any write fails after mutation started, clear
//!   local composition tracking immediately so we never double-write or corrupt text.

use akshar_win_proto::ProtoAction;

/// Atomic TSF edit operations produced by [`plan_edit_ops`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum EditOp {
    /// Start a new composition or replace the owned composition range after verifying
    /// `expected_existing` matches `GetText` on the range; apply underline display attribute
    /// and place selection at `caret_utf16`.
    SetComposition {
        expected_existing: Option<String>,
        text: String,
        caret_utf16: u32,
    },
    /// Clear the owned composition range to empty and call `EndComposition`.
    ClearComposition { expected_existing: String },
    /// Shift caret range back by `utf16_len`, verify via `GetText` that `expected_suffix`
    /// (when known) matches the live document, and replace that span with `""`.
    DeleteBeforeCaretVerified {
        utf16_len: u32,
        expected_suffix: Option<String>,
    },
    /// Commit final text cleanly (ending any active composition first).
    CommitText { text: String },
}

/// Per-context local composition tracking in `akshar-tsf.dll`.
#[derive(Debug, Default, Clone)]
pub struct CompositionTracker {
    pub has_active_composition: bool,
    pub active_preedit_text: String,
    pub last_committed_text: Option<String>,
    pub supports_read_replace: bool,
    pub mutation_failed: bool,
}

impl CompositionTracker {
    /// Creates a tracker configured with whether the context supports read/replace.
    pub fn new(supports_read_replace: bool) -> Self {
        Self {
            has_active_composition: false,
            active_preedit_text: String::new(),
            last_committed_text: None,
            supports_read_replace,
            mutation_failed: false,
        }
    }

    /// Resets composition tracking when the host program terminates our composition
    /// via `ITfCompositionSink::OnCompositionTerminated`.
    pub fn on_composition_terminated(&mut self) {
        self.has_active_composition = false;
        self.active_preedit_text.clear();
        self.last_committed_text = None;
        self.mutation_failed = false;
    }

    /// Resets all tracking on focus loss or caret jump.
    pub fn reset(&mut self) {
        self.has_active_composition = false;
        self.active_preedit_text.clear();
        self.last_committed_text = None;
        self.mutation_failed = false;
    }

    /// Records that a TSF write failed; clears composition state so we never retry blindly.
    pub fn mark_mutation_failed(&mut self) {
        self.mutation_failed = true;
        self.has_active_composition = false;
        self.active_preedit_text.clear();
        self.last_committed_text = None;
    }
}

/// Converts a sequence of [`ProtoAction`]s into verified TSF [`EditOp`]s while
/// advancing `tracker`.
pub fn plan_edit_ops(actions: &[ProtoAction], tracker: &mut CompositionTracker) -> Vec<EditOp> {
    let mut ops = Vec::with_capacity(actions.len());
    tracker.mutation_failed = false;

    for action in actions {
        match action {
            ProtoAction::SetPreedit { text, caret_utf16 } => {
                let expected = if tracker.has_active_composition {
                    Some(tracker.active_preedit_text.clone())
                } else {
                    None
                };
                tracker.has_active_composition = true;
                tracker.active_preedit_text = text.clone();
                tracker.last_committed_text = None;
                ops.push(EditOp::SetComposition {
                    expected_existing: expected,
                    text: text.clone(),
                    caret_utf16: *caret_utf16,
                });
            }
            ProtoAction::ClearPreedit => {
                if tracker.has_active_composition {
                    let expected = std::mem::take(&mut tracker.active_preedit_text);
                    tracker.has_active_composition = false;
                    ops.push(EditOp::ClearComposition {
                        expected_existing: expected,
                    });
                }
            }
            ProtoAction::DeleteBeforeCaret(n_utf16) => {
                if *n_utf16 == 0 || !tracker.supports_read_replace {
                    continue;
                }
                if tracker.has_active_composition {
                    let expected = std::mem::take(&mut tracker.active_preedit_text);
                    tracker.has_active_composition = false;
                    ops.push(EditOp::ClearComposition {
                        expected_existing: expected,
                    });
                }
                let expected_suffix = tracker
                    .last_committed_text
                    .take()
                    .filter(|s| utf16_len(s) == *n_utf16);
                ops.push(EditOp::DeleteBeforeCaretVerified {
                    utf16_len: *n_utf16,
                    expected_suffix,
                });
            }
            ProtoAction::CommitText(text) => {
                if tracker.has_active_composition {
                    let expected = std::mem::take(&mut tracker.active_preedit_text);
                    tracker.has_active_composition = false;
                    ops.push(EditOp::ClearComposition {
                        expected_existing: expected,
                    });
                }
                tracker.last_committed_text = Some(text.clone());
                ops.push(EditOp::CommitText { text: text.clone() });
            }
            ProtoAction::ShowCandidates(_)
            | ProtoAction::UpdateCandidates(_)
            | ProtoAction::HideCandidates
            | ProtoAction::ModeChanged(_) => {}
        }
    }

    ops
}

/// Verifies whether `actual_utf16` read from the document via `ITfRange::GetText`
/// authorizes a safe `DeleteBeforeCaretVerified` mutation.
pub fn verify_delete_target(
    actual_utf16: &[u16],
    requested_utf16_len: u32,
    expected_suffix: Option<&str>,
) -> bool {
    if actual_utf16.len() != requested_utf16_len as usize {
        return false;
    }
    if let Some(expected) = expected_suffix {
        let mut iter = expected.encode_utf16();
        for &unit in actual_utf16 {
            if iter.next() != Some(unit) {
                return false;
            }
        }
        return iter.next().is_none();
    }
    true
}

/// Verifies whether the live text inside our owned composition range still matches
/// what we last wrote before replacing it.
pub fn verify_owned_range(actual_utf16: &[u16], expected: &str) -> bool {
    let mut iter = expected.encode_utf16();
    for &unit in actual_utf16 {
        if iter.next() != Some(unit) {
            return false;
        }
    }
    iter.next().is_none()
}

/// Returns the UTF-16 code-unit length of `s`.
pub fn utf16_len(s: &str) -> u32 {
    let n: usize = s.chars().map(char::len_utf16).sum();
    u32::try_from(n).unwrap_or(u32::MAX)
}
