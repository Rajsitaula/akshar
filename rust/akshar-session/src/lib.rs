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

//! Platform-independent desktop typing state machine shared across Windows (TSF),
//! macOS (InputMethodKit), and Linux (IBus, Fcitx5).
//!
//! Design invariants:
//! - `#![forbid(unsafe_code)]`, zero dependencies besides `akshar-core`.
//! - Pure deterministic state machine: no system calls, clocks, threads, files,
//!   logging, or global mutable state. Time and calendar day arrive as values.
//! - Privacy-safe diagnostics: `Debug` output never reveals typed text.
//!
//! # Quick Example
//!
//! ```
//! use akshar_core::{Candidate, CandidateKind, SuggestionResponse};
//! use akshar_session::{
//!     Action, EngineAnswer, FieldKind, FocusContext, KeyEvent, Modifiers, PhysicalKey, Session,
//!     SessionEvent, SessionSettings,
//! };
//!
//! let mut session = Session::new(SessionSettings::default());
//! let _ = session.handle(SessionEvent::FocusIn(FocusContext::of(FieldKind::Text)));
//!
//! let _ = session.handle(SessionEvent::Key(KeyEvent::press(
//!     PhysicalKey::KeyM,
//!     Some("m"),
//!     Modifiers::NONE,
//! )));
//! let actions_a = session.handle(SessionEvent::Key(KeyEvent::press(
//!     PhysicalKey::KeyA,
//!     Some("a"),
//!     Modifiers::NONE,
//! )));
//! let gen_a = actions_a
//!     .iter()
//!     .find_map(|a| match a {
//!         Action::RequestEngine(r) => Some(r.generation),
//!         _ => None,
//!     })
//!     .unwrap();
//!
//! let wait = session.handle(SessionEvent::Key(KeyEvent::press(
//!     PhysicalKey::Space,
//!     Some(" "),
//!     Modifiers::NONE,
//! )));
//! assert_eq!(
//!     wait,
//!     vec![Action::WaitForEngine {
//!         generation: gen_a,
//!         timeout_ms: 25,
//!     }]
//! );
//!
//! let reply = EngineAnswer {
//!     generation: gen_a,
//!     result: Ok(SuggestionResponse {
//!         candidates: vec![Candidate {
//!             text: "म".to_owned(),
//!             secondary_text: None,
//!             raw_typed_text: None,
//!             confidence: 0.99,
//!             kind: CandidateKind::Word,
//!             is_auto_commit: true,
//!             is_verbatim: false,
//!             is_eligible_for_user_removal: true,
//!         }],
//!         auto_commit_index: Some(0),
//!         smart_phrase_replace_utf16: 0,
//!         generation: gen_a,
//!     }),
//! };
//! let done = session.handle(SessionEvent::EngineAnswer(reply));
//! assert!(done.contains(&Action::CommitText("म ".to_owned())));
//! assert!(done.contains(&Action::SwallowKey));
//! ```

#![forbid(unsafe_code)]

pub mod direct;
pub mod keys;
pub mod session;
pub mod types;

pub use direct::{
    ascii_digit_to_devanagari, map_bakaman_ascii_key, map_direct_alphabet_ascii_key,
    map_direct_ascii_key, map_hardware_ascii_key, map_physical_direct_key,
    map_preeti_half_shift_ascii_key, map_unicode_phonetic_ascii_key, BakamanVariant, DirectLayout,
    EngineUnicodeAdapter, HardwareLayout, BAKAMAN_KEY_COUNT, PREETI_HOOK_CHAR, PREETI_HOOK_STR,
};
pub use keys::{KeyEvent, KeyPhase, Modifiers, PhysicalKey, Shortcut};
pub use session::{Session, MAX_COMPOSING_CHARS};
pub use types::{
    Action, CandidateList, CandidateRow, EngineAnswer, EngineRequest, FieldKind, FocusContext,
    HostCapabilities, InlineDisplay, LearningAction, SessionClock, SessionEvent, SessionSettings,
    TypingMode,
};
