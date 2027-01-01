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

//! Seeded randomized property tests (250,000+ event sequences) verifying:
//! - zero panics across all event orders, modes, and async delays;
//! - zero lost, doubled, or reordered characters under async/out-of-order/timeout replies;
//! - pass-on and write never emitted together improperly;
//! - protected fields strictly silent, private sessions never learning;
//! - all buffers empty after FocusOut.

mod common;

use std::sync::Arc;

use akshar_core::traits::UnicodeProcessor;
use akshar_core::{CandidateKind, CoreError, SuggestionResponse};
use akshar_session::{
    Action, DirectLayout, EngineAnswer, FieldKind, FocusContext, HostCapabilities, InlineDisplay,
    KeyEvent, KeyPhase, Modifiers, PhysicalKey, Session, SessionClock, SessionEvent,
    SessionSettings, TypingMode,
};
use common::{key_char, word_cand, FakeEngine, FakeEngineMode, FakeHost, TestUnicodeProcessor};

/// Deterministic SplitMix64 PRNG (zero external dependencies, identical on 32-bit and 64-bit).
struct Rng {
    state: u64,
}

impl Rng {
    fn new(seed: u64) -> Self {
        Self { state: seed }
    }

    fn next_u64(&mut self) -> u64 {
        self.state = self.state.wrapping_add(0x9E37_79B9_7F4A_7C15);
        let mut z = self.state;
        z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
        z ^ (z >> 31)
    }

    fn gen_range(&mut self, upper: usize) -> usize {
        (self.next_u64() % (upper as u64)) as usize
    }

    fn gen_bool(&mut self) -> bool {
        (self.next_u64() & 1) != 0
    }
}

fn random_mode(rng: &mut Rng) -> TypingMode {
    match rng.gen_range(7) {
        0 => TypingMode::RomanizedMixed,
        1 => TypingMode::RomanizedNepaliOnly,
        2 => TypingMode::Direct(DirectLayout::TraditionalBakaman),
        3 => TypingMode::Direct(DirectLayout::PreetiHalfShift),
        4 => TypingMode::Direct(DirectLayout::UnicodePhonetic),
        5 => TypingMode::Direct(DirectLayout::NepaliAlphabet),
        _ => TypingMode::English,
    }
}

fn random_field(rng: &mut Rng) -> FieldKind {
    match rng.gen_range(9) {
        0 => FieldKind::Text,
        1 => FieldKind::Password,
        2 => FieldKind::Pin,
        3 => FieldKind::Number,
        4 => FieldKind::Email,
        5 => FieldKind::Address,
        6 => FieldKind::Terminal,
        7 => FieldKind::Game,
        _ => FieldKind::Unknown,
    }
}

fn random_key(rng: &mut Rng) -> KeyEvent {
    let phase = if rng.gen_range(5) == 0 {
        KeyPhase::Release
    } else {
        KeyPhase::Press
    };
    let modifiers = match rng.gen_range(12) {
        0 => Modifiers::SHIFT,
        1 => Modifiers::CTRL,
        2 => Modifiers::ALT,
        3 => Modifiers::META,
        4 => Modifiers::ALT_GR,
        5 => Modifiers {
            ctrl: true,
            alt: true,
            alt_gr: true,
            ..Modifiers::NONE
        },
        6 => Modifiers {
            caps_lock: true,
            ..Modifiers::NONE
        },
        7 => Modifiers::CTRL_SHIFT,
        8 => Modifiers {
            num_lock: true,
            ..Modifiers::NONE
        },
        _ => Modifiers::NONE,
    };

    if phase == KeyPhase::Release {
        let phys = match rng.gen_range(8) {
            0 => PhysicalKey::KeyA,
            1 => PhysicalKey::KeyS,
            2 => PhysicalKey::Space,
            3 => PhysicalKey::Backspace,
            4 => PhysicalKey::Enter,
            5 => PhysicalKey::Escape,
            6 => PhysicalKey::ArrowDown,
            _ => PhysicalKey::Digit1,
        };
        return KeyEvent::release(phys, modifiers);
    }

    let repeat = rng.gen_range(8) == 0;
    let ev = match rng.gen_range(24) {
        0..=7 => {
            let letters = [
                'a', 'n', 'm', 's', 't', 'e', 'k', 'r', 'p', 'i', 'A', 'S', 'T',
            ];
            let ch = letters[rng.gen_range(letters.len())];
            let (phys, _) = PhysicalKey::from_us_qwerty(ch).unwrap();
            let mut s = String::new();
            s.push(ch);
            KeyEvent::press(phys, Some(&s), modifiers)
        }
        8..=10 => {
            let digits = ['0', '1', '2', '3', '4', '5', '6', '9'];
            let ch = digits[rng.gen_range(digits.len())];
            let (phys, _) = PhysicalKey::from_us_qwerty(ch).unwrap();
            let mut s = String::new();
            s.push(ch);
            KeyEvent::press(phys, Some(&s), modifiers)
        }
        11 => KeyEvent::press(PhysicalKey::Space, Some(" "), modifiers),
        12 => KeyEvent::press(PhysicalKey::Enter, None, modifiers),
        13 => KeyEvent::press(PhysicalKey::Tab, None, modifiers),
        14 => KeyEvent::press(PhysicalKey::Escape, None, modifiers),
        15 => KeyEvent::press(PhysicalKey::Backspace, None, modifiers),
        16 => KeyEvent::press(PhysicalKey::ArrowDown, None, modifiers),
        17 => KeyEvent::press(PhysicalKey::ArrowUp, None, modifiers),
        18 => KeyEvent::press(PhysicalKey::ArrowLeft, None, modifiers),
        19 => KeyEvent::press(PhysicalKey::Home, None, modifiers),
        20 => KeyEvent::press(PhysicalKey::Period, Some("."), modifiers),
        21 => KeyEvent::press(PhysicalKey::BracketLeft, Some("["), modifiers),
        22 => KeyEvent::dead_key(PhysicalKey::Backquote, modifiers),
        _ => KeyEvent::press(PhysicalKey::ShiftLeft, None, modifiers),
    };
    ev.with_repeat(repeat)
}

/// 220,000 seeded random multi-event sequences exercising every mode, field, async race,
/// protected field silence, FocusOut cleanup, and FakeHost protocol invariants.
#[test]
fn seeded_220k_random_sequences_preserve_all_state_machine_invariants() {
    const SEQUENCES: usize = 220_000;
    let mut rng = Rng::new(0xA458_A201_2027_0101);
    let unicode: Arc<dyn UnicodeProcessor> = Arc::new(TestUnicodeProcessor);
    let mut engine = FakeEngine::new();

    for seq in 0..SEQUENCES {
        engine.mode = match seq % 11 {
            0 => FakeEngineMode::StubUnsupported,
            1 => FakeEngineMode::AlwaysError,
            _ => FakeEngineMode::Normal,
        };

        let settings = SessionSettings {
            mode: random_mode(&mut rng),
            inline_display: if rng.gen_bool() {
                InlineDisplay::Nepali
            } else {
                InlineDisplay::Roman
            },
            nepali_digits: rng.gen_bool(),
            next_word_suggestions: rng.gen_range(4) == 0,
            direct_layout_suggestions: rng.gen_range(4) == 0,
            bakaman_preeti_ikar_reorder: rng.gen_bool(),
            learning_enabled: rng.gen_bool(),
            use_personal_data: rng.gen_bool(),
            max_candidates: (rng.gen_range(8) + 1) as u8,
            engine_wait_timeout_ms: if rng.gen_range(5) == 0 { 0 } else { 25 },
            ..SessionSettings::default()
        };

        let mut session = if rng.gen_range(6) == 0 {
            Session::new(settings)
        } else {
            Session::with_unicode_processor(settings, Arc::clone(&unicode))
        };
        let mut host = FakeHost::new();

        let initial_field = random_field(&mut rng);
        let initial_private = rng.gen_range(5) == 0;
        let focus = FocusContext::of(initial_field)
            .with_private_session(initial_private)
            .with_capabilities(HostCapabilities {
                can_delete_before_caret: rng.gen_range(6) != 0,
                tracks_caret_moves: rng.gen_range(6) != 0,
            });
        let init_actions = session.handle(SessionEvent::FocusIn(focus));
        host.apply(&init_actions, None);

        let mut active_wait_key: Option<KeyEvent> = None;
        // While a private session has the focus, nothing may be learned.
        let mut private_now = initial_private;
        let mut learned_before_private = 0;
        let steps = 4 + rng.gen_range(9);
        for _ in 0..steps {
            let silent_before = session.is_silent();

            let (actions, trigger_key) = match rng.gen_range(16) {
                0..=9 => {
                    let key = random_key(&mut rng);
                    // Any new key flushes an abandoned wait inside Session.
                    host.pending_wait = None;
                    active_wait_key = None;
                    let acts = session.handle(SessionEvent::Key(key.clone()));
                    (acts, Some(key))
                }
                10 => {
                    // Deliver an in-flight engine answer (possibly out-of-order!) or stale answer.
                    if !host.pending_requests.is_empty() {
                        let idx = rng.gen_range(host.pending_requests.len());
                        let req = host.pending_requests.remove(idx);
                        let ans = engine.answer(&req);
                        let wait_key =
                            if host.pending_wait.is_some_and(|(g, _)| g == ans.generation) {
                                host.pending_wait = None;
                                active_wait_key.take()
                            } else {
                                None
                            };
                        let acts = session.handle(SessionEvent::EngineAnswer(ans));
                        (acts, wait_key)
                    } else {
                        let stale = EngineAnswer {
                            generation: 999_999,
                            result: Err(CoreError::Cancelled),
                        };
                        (session.handle(SessionEvent::EngineAnswer(stale)), None)
                    }
                }
                11 => {
                    if let Some((gen, _)) = host.pending_wait.take() {
                        let wait_key = active_wait_key.take();
                        (
                            session.handle(SessionEvent::EngineWaitTimedOut { generation: gen }),
                            wait_key,
                        )
                    } else {
                        (
                            session.handle(SessionEvent::EngineWaitTimedOut { generation: 42 }),
                            None,
                        )
                    }
                }
                12 => {
                    host.pending_wait = None;
                    active_wait_key = None;
                    (session.handle(SessionEvent::CaretMoved), None)
                }
                13 => {
                    let idx = rng.gen_range(6);
                    host.pending_wait = None;
                    active_wait_key = None;
                    (
                        session.handle(SessionEvent::CandidateClicked { index: idx }),
                        None,
                    )
                }
                14 => {
                    let mut next_settings = session.settings().clone();
                    next_settings.mode = random_mode(&mut rng);
                    next_settings.inline_display = if rng.gen_bool() {
                        InlineDisplay::Nepali
                    } else {
                        InlineDisplay::Roman
                    };
                    if next_settings.mode != session.settings().mode {
                        host.pending_wait = None;
                        active_wait_key = None;
                    }
                    (
                        session.handle(SessionEvent::UpdateSettings(next_settings)),
                        None,
                    )
                }
                _ => {
                    private_now = rng.gen_range(5) == 0;
                    learned_before_private = host.learning_log.len();
                    let next_focus =
                        FocusContext::of(random_field(&mut rng)).with_private_session(private_now);
                    host.pending_wait = None;
                    active_wait_key = None;
                    host.pending_requests.clear();
                    (session.handle(SessionEvent::FocusIn(next_focus)), None)
                }
            };

            // If we were in a protected field, verify complete silence!
            if silent_before && trigger_key.is_some() {
                assert_eq!(
                    actions,
                    vec![Action::PassThroughKey],
                    "protected field must only PassThroughKey"
                );
                assert!(session.buffers_are_empty());
            } else if silent_before && !actions.is_empty() {
                // Only FocusIn into a non-silent field may emit ModeChanged.
                for a in &actions {
                    assert!(
                        !matches!(
                            a,
                            Action::RequestEngine(_)
                                | Action::ShowCandidates(_)
                                | Action::UpdateCandidates(_)
                                | Action::Learn(_)
                                | Action::SetPreedit { .. }
                                | Action::CommitText(_)
                        ),
                        "forbidden action {a:?} emitted in a protected field"
                    );
                }
            }

            host.apply(&actions, trigger_key.as_ref());
            if private_now {
                assert_eq!(host.learning_log.len(), learned_before_private);
            }

            if host.pending_wait.is_some() && active_wait_key.is_none() {
                active_wait_key = trigger_key.clone();
            }

            // Resolve pending waits most of the time so key triggers complete cleanly.
            if let Some((wait_gen, _)) = host.pending_wait {
                if rng.gen_range(5) != 0 {
                    host.pending_wait = None;
                    let wait_key = active_wait_key.take();
                    let follow = if rng.gen_bool() {
                        let req = host
                            .pending_requests
                            .iter()
                            .position(|r| r.generation == wait_gen)
                            .map(|i| host.pending_requests.remove(i));
                        if let Some(r) = req {
                            session.handle(SessionEvent::EngineAnswer(engine.answer(&r)))
                        } else {
                            session.handle(SessionEvent::EngineWaitTimedOut {
                                generation: wait_gen,
                            })
                        }
                    } else {
                        session.handle(SessionEvent::EngineWaitTimedOut {
                            generation: wait_gen,
                        })
                    };
                    host.apply(&follow, wait_key.as_ref());
                }
            }
        }

        // End every sequence with FocusOut and verify zero lingering buffers or UI!
        let out_actions = session.handle(SessionEvent::FocusOut);
        host.apply(&out_actions, None);
        assert!(
            session.buffers_are_empty(),
            "buffers not empty after FocusOut on sequence {seq}"
        );
        assert!(host.preedit.is_none());
        assert!(host.candidates.is_none());
    }
}

/// 40,000 seeded randomized typing sequences specifically asserting ZERO lost, ZERO doubled,
/// and ZERO reordered letters under arbitrary async delays, out-of-order replies, and timeouts.
#[test]
fn seeded_40k_async_typing_sequences_never_lose_double_or_reorder_letters() {
    const SEQUENCES: usize = 40_000;
    let mut rng = Rng::new(0x5EED_4000_2027_CAFE);

    // Bijective identity-tagged engine: maps any Roman word W -> "[W]" so every single
    // character and word boundary can be verified verbatim with zero ambiguity!
    let answer_for = |req: &akshar_session::EngineRequest, unsupported: bool| -> EngineAnswer {
        if unsupported {
            return EngineAnswer {
                generation: req.generation,
                result: Err(CoreError::unsupported("translit", "transliterate")),
            };
        }
        let w = &req.request.composing;
        EngineAnswer {
            generation: req.generation,
            result: Ok(SuggestionResponse {
                candidates: vec![word_cand(&format!("<{w}>"), true, false)],
                auto_commit_index: Some(0),
                smart_phrase_replace_utf16: 0,
                generation: req.generation,
            }),
        }
    };

    for seq in 0..SEQUENCES {
        let mut session = Session::new(SessionSettings {
            inline_display: if rng.gen_bool() {
                InlineDisplay::Nepali
            } else {
                InlineDisplay::Roman
            },
            engine_wait_timeout_ms: if rng.gen_range(6) == 0 { 0 } else { 25 },
            ..SessionSettings::default()
        });
        session.handle(SessionEvent::SetClock(SessionClock {
            epoch_day: 20_819,
            now_ms: seq as u64,
        }));
        let mut host = FakeHost::new();

        let word_count = 1 + rng.gen_range(4);
        let mut expected_words: Vec<(String, char)> = Vec::with_capacity(word_count);

        for w_idx in 0..word_count {
            let word_len = 1 + rng.gen_range(7);
            let mut roman = String::with_capacity(word_len);
            for _ in 0..word_len {
                let c = (b'a' + (rng.gen_range(26) as u8)) as char;
                roman.push(c);
                let ev = key_char(c);
                let actions = session.handle(SessionEvent::Key(ev.clone()));
                host.apply(&actions, Some(&ev));

                // Randomly deliver 0, 1, or out-of-order pending answers right now!
                if !host.pending_requests.is_empty() && rng.gen_range(3) == 0 {
                    let pick = rng.gen_range(host.pending_requests.len());
                    let req = host.pending_requests.remove(pick);
                    let ans = answer_for(&req, rng.gen_range(8) == 0);
                    let a = session.handle(SessionEvent::EngineAnswer(ans));
                    host.apply(&a, None);
                }
            }

            // Pick a terminator: Space, Enter, Tab, or comma.
            let (term_key, sep) = match (w_idx + rng.gen_range(4)) % 4 {
                0 => (
                    KeyEvent::press(PhysicalKey::Space, Some(" "), Modifiers::NONE),
                    ' ',
                ),
                1 => (
                    KeyEvent::press(PhysicalKey::Enter, None, Modifiers::NONE),
                    '\n',
                ),
                2 => (
                    KeyEvent::press(PhysicalKey::Tab, None, Modifiers::NONE),
                    '\t',
                ),
                _ => (key_char(','), ','),
            };
            let actions = session.handle(SessionEvent::Key(term_key.clone()));
            host.apply(&actions, Some(&term_key));

            if let Some((wait_gen, _)) = host.pending_wait.take() {
                let follow = if rng.gen_bool() {
                    let req = host
                        .pending_requests
                        .iter()
                        .position(|r| r.generation == wait_gen)
                        .map(|i| host.pending_requests.remove(i))
                        .expect("pending request must exist for wait_gen");
                    let ans = answer_for(&req, rng.gen_range(7) == 0);
                    session.handle(SessionEvent::EngineAnswer(ans))
                } else {
                    session.handle(SessionEvent::EngineWaitTimedOut {
                        generation: wait_gen,
                    })
                };
                host.apply(&follow, Some(&term_key));
            }

            // Flush any remaining stale requests late; they MUST NOT alter the document!
            while let Some(stale) = host.pending_requests.pop() {
                let a = session.handle(SessionEvent::EngineAnswer(answer_for(&stale, false)));
                assert!(a.is_empty(), "late stale answer must be ignored");
            }

            expected_words.push((roman, sep));
        }

        assert!(host.preedit.is_none());

        // Reconstruct the exact sequence of words from host.document:
        // each word MUST appear once, in exact order, either as `<roman>` or verbatim `roman`,
        // followed immediately by its exact separator!
        let mut cursor = host.document.as_str();
        for (roman, sep) in &expected_words {
            let converted = format!("<{roman}>");
            if let Some(rest) = cursor.strip_prefix(&converted) {
                cursor = rest;
            } else if let Some(rest) = cursor.strip_prefix(roman.as_str()) {
                cursor = rest;
            } else {
                panic!(
                    "seq {seq}: lost, doubled, or reordered word! expected '{converted}' or '{roman}', remaining doc={cursor:?}, full doc={:?}",
                    host.document
                );
            }
            let Some(rest) = cursor.strip_prefix(*sep) else {
                panic!(
                    "seq {seq}: missing or doubled separator {sep:?}, remaining doc={cursor:?}, full doc={:?}",
                    host.document
                );
            };
            cursor = rest;
        }
        assert!(
            cursor.is_empty(),
            "seq {seq}: unexpected trailing characters {cursor:?} in doc {:?}",
            host.document
        );
    }

    // Touch CandidateKind to confirm no unused import warnings.
    assert_eq!(CandidateKind::Word, CandidateKind::Word);
}
